# SmartCard — bản đồ luồng hiện tại

Đối chiếu source ngày 24/12/2026 tại `D:\ATBM-SYSTEM\backend`. Các đường dẫn dưới đây tính từ thư mục backend. Đây là luồng code, không xác nhận bản Docker hoặc CAP đang chạy đã được cập nhật.

## 1. Thành phần và giao tiếp

```mermaid
flowchart TD
    FE["FE: trình duyệt"] --> BE["BE: quyền, challenge, phiên"]
    FE --> Agent["Local Agent: HTTP 18787"]
    Agent --> BE
    Agent --> Oracle["Oracle: TCP 9025"]
    Oracle --> Card["Applet: APDU, khóa, hồ sơ"]
    BE --> DB["MySQL: liên kết và lịch sử"]
```

| Thành phần | Trách nhiệm / source |
|---|---|
| FE | `SmartCard-FE/src/web/main.jsx`: thao tác; `localCardAgent.js`: HTTP Agent |
| BE | `SmartCard-BE/src/main/java/vn/kma/idp`: quyền, gán/thu hồi, challenge, xác minh chữ ký, phiên |
| Agent 18787 | `kma-card-agent/.../LocalBridgeServer.java`: quyền và endpoint; `CardClient.java`: đóng gói APDU |
| Oracle 9025 | `SimulatorTransport.java`: Oracle Socket Provider → applet trong simulator. Cổng này không phải HTTP |
| Applet | `SmartCard-FE/card-applet/src/kma/idp/card/IdentityApplet.java`: `process`, `deselect` |
| MOCK / PCSC | `InMemorySimulatorTransport.java`: mô phỏng riêng trong Java; `PcscTransport.java`: đầu đọc/chip thật |

Compose build **`./SmartCard-BE`** và **`./SmartCard-FE`**, không build thư mục trùng tên khác. `compose.yaml` + `compose.override.yaml`: web 8787, BE 18080, MySQL 13306. Agent và Oracle chạy riêng trên Windows, không nằm trong Compose.

## 2. AES: dữ liệu và hai hộp khóa

| Lớp | Thuật toán / logic | File, hàm |
|---|---|---|
| Khóa dữ liệu DEK | AES-128, ngẫu nhiên 16 byte; không lấy trực tiếp PIN làm DEK | Applet `PinKeyVault.prepareReset`, `initialize` |
| Dẫn xuất khóa bọc | PBKDF2-HMAC-SHA256, 4.096 vòng, salt ngẫu nhiên 16 byte | Applet `PinKeyVault.derive` |
| Hộp PIN và hộp PUK | Hai bản bọc cùng DEK bằng AES-GCM; mỗi hộp 60 byte = salt16 + nonce12 + DEK mã hóa16 + tag16; AAD phân biệt loại hộp | `PinKeyVault.stage`, `unlock`, `apply` |
| Hồ sơ và ảnh | AES-128-CBC, IV ngẫu nhiên 16 byte, padding PKCS#7; dữ liệu rõ chỉ dùng khi xử lý/đọc | `IdentityApplet.process` nhánh 52/54; `PortraitStore.encryptTail`, `read` |
| Kết thúc phiên | Xóa khóa rõ và dữ liệu tạm; reset trạng thái xác thực PIN/PUK | `CardClient.closeSession` → INS58; applet `deselect`, `PinKeyVault.close` |

Đổi PIN hoặc PUK chỉ bọc lại DEK, không mã hóa lại toàn bộ hồ sơ, không đổi RSA/Card ID. Reset để cấp lại sinh DEK mới. Bản MOCK tương ứng nằm tại `kma-card-agent/.../PinKeyVault.java`, `InMemorySimulatorTransport.java`, `MockPortraitStore.java`.

SHA-256 của gói truyền dùng đối chiếu dữ liệu; không phải MAC cho ciphertext CBC lưu trên thẻ. APDU đọc trả dữ liệu rõ cho Agent sau xác thực; không có secure messaging APDU trong luồng này.

## 3. RSA và xác thực thẻ

Khi thẻ được dùng để đăng nhập ứng dụng qua SSO, luồng ký challenge bên dưới vẫn thực hiện tại IdP. Ứng dụng chỉ nhận code/token từ IdP; không gọi Agent hoặc nhận file thẻ. Xem [SSO_IMPLEMENTATION.md](SSO_IMPLEMENTATION.md).

RSA-2048 sinh trong applet; private key không có lệnh xuất, BE chỉ giữ public key SPKI và liên kết tài khoản. Chữ ký dùng **SHA-256 + RSA PKCS#1 v1.5** (`SHA256withRSA`), không dùng RSA để mã hóa ảnh/hồ sơ. Fingerprint là SHA-256 của public key DER.

```mermaid
sequenceDiagram
    participant FE as FE
    participant Agent as Agent
    participant BE as BE
    participant Card as Applet
    FE->>Agent: username + PIN, card/login
    Agent->>BE: smart-card/start, username
    BE-->>Agent: challenge + selector thẻ
    Agent->>Card: SELECT → VERIFY PIN → SIGN
    Card-->>Agent: chữ ký RSA
    Agent-->>FE: challengeId + chữ ký
    FE->>BE: smart-card/verify
    BE-->>FE: phiên hoặc bước MFA
```

- BE chọn thẻ đang hoạt động của tài khoản; challenge gắn credential, có hạn và chỉ tiêu thụ một lần khi xác minh thành công.
- Agent chọn đúng thẻ bằng selector do BE trả, giải Base64 rồi ký **raw bytes** dài 32–100 byte. PIN không gửi lên BE.
- BE kiểm tra trạng thái tài khoản/thẻ, hạn và chữ ký; MFA vẫn áp dụng trước khi cấp phiên.
- Source: FE `cardSignIn`; Agent `handleLogin`, `CardClient.signChallenge`; applet `process` INS40/30; BE `CardAgentController.start`, `AuthService.challenge/verify`, `SmartCardProofService.verify`.

### BE biết ai đăng nhập bằng cách nào?

**Có gửi username lên BE. Không gửi file thẻ `.bin`, PIN hoặc private key lên BE.** Username xác định tài khoản muốn đăng nhập; chữ ký chứng minh sử dụng được thẻ đã cấp cho tài khoản đó.

Ví dụ nhập **username A + PIN của thẻ A**, trong khi simulator đang chạy thẻ B:

1. FE `cardSignIn` gọi Agent `POST /card/login` với username A và PIN.
2. Agent `handleLogin` → `AgentBackend.start` gửi **chỉ username A** đến BE `POST /api/v1/auth/smart-card/start`.
3. BE `CardAgentController.start` tra MySQL theo username → tài khoản → credential/thẻ đang ACTIVE. BE tạo challenge gắn với tài khoản và credential, trả `challengeId`, `payload`, `cardSelector`. Selector là SHA-256 của Card ID, dùng chọn thẻ, không phải bằng chứng đăng nhập.
4. Agent `OracleCardInventory.loginCard` tìm đúng thẻ theo selector. Nếu đang chạy B: lưu và dừng B → nạp file `card-<slotA>.bin` vào Oracle trên **cùng cổng9025**. File A nằm trên máy chạy Agent; không được upload lên BE.
5. `CardClient.signChallenge` SELECT applet → INS40 kiểm tra PIN → INS30 ký challenge bằng private key A. PIN sai thì không ký; chỉ biết username hoặc chọn đúng file chưa đủ để đăng nhập.
6. Agent trả **`challengeId` + `signature`** cho FE. FE gửi hai giá trị này đến BE `POST /api/v1/auth/smart-card/verify`.
7. BE tra challengeId để biết tài khoản/credential đã gắn ở bước3, dùng public key đã đăng ký để kiểm tra chữ ký, trạng thái và thời hạn. Thành công mới tiêu thụ challenge rồi tiếp tục MFA/cấp phiên; không cần gửi lại username ở bước này.

| Dữ liệu | Đi đến đâu? |
|---|---|
| Username A | FE → Agent → BE để xác định tài khoản |
| PIN A | Chế độ REQUEST_BODY: FE → Agent → applet; không gửi BE. Chế độ NATIVE_DIALOG: nhập tại Agent |
| File `.bin` A | Ổ đĩa máy chạy Agent → Oracle Simulator để khôi phục bộ nhớ thẻ |
| Challenge | BE → Agent → applet để ký |
| Challenge ID và chữ ký | Agent → FE → BE để xác minh |
| Public key A | BE đã lưu khi cấp thẻ; dùng xác minh chữ ký |
| Private key RSA / DEK AES | Trong trạng thái thẻ; không có trong request đăng nhập gửi BE |

**Câu trả lời khi trình bày:** “Hệ thống biết tài khoản từ username gửi lên backend. Backend tạo challenge gắn với tài khoản và thẻ đã đăng ký. Agent nạp đúng thẻ, xác thực PIN rồi yêu cầu thẻ ký. Backend dùng public key đã lưu để xác minh chữ ký; file thẻ và khóa bí mật không gửi lên backend.”

## 4. Tạo thẻ và kho Oracle

**Tạo thẻ ảo mới = tạo slot và trạng thái simulator mới, cài một instance applet, sinh Card ID/RSA/DEK riêng.** Không copy thẻ đã cấp để tạo thẻ khác. Thẻ vật lý mới là chip khác được cài applet; tạo bản ghi DB không tạo ra chip.

```mermaid
flowchart TD
    Refresh["Đồng bộ kho với BE"] --> Free{"Còn thẻ FREE?"}
    Free -->|Có| List["Trả danh sách theo quyền"]
    Free -->|Không, có quyền quản trị| Save["Lưu và dừng thẻ đang chạy"]
    Save --> New["Slot mới → Oracle → cài CAP"]
    New --> Init["Applet sinh ID và khóa riêng"]
    Init --> Commit["Lưu snapshot và index rồi công bố"]
    Commit --> List
```

- Một cổng **9025**, một thẻ đang chạy; có thể có nhiều file trạng thái. Chọn B: lưu/dừng A → nạp file B. Chọn A lại: khôi phục file A. Không cần người dùng tự khởi động lại cổng.
- Khi không còn FREE, chỉ người có quyền quản trị được bổ sung một thẻ dự phòng. Người thường chỉ thấy và truy cập thẻ được cấp.
- `oracle-simulator/state/card-<slotId>.bin`: bộ nhớ từng thẻ; `inventory.properties`: slot ↔ Card ID; `reset.pending`: đối chiếu reset bị mất phản hồi; `managed/`: log và tiến trình đang quản lý. Slot không đổi khi đổi chủ.
- Lỗi lưu, thiếu file hoặc trùng ID: dừng chuyển/công bố; không thay bằng thẻ trắng.
- Source: `OracleCardInventory.synchronize/create/activate/refreshed`; `OracleSimulatorRuntime.load/save`; `oracle-simulator/runtime-control.ps1`; `SimulatorProcess.cs`; `card-applet/tools/InstallApplet.java`.

## 5. Nạp, đọc và cấp hồ sơ

| Thao tác | Luồng xử lý chính |
|---|---|
| Nạp hồ sơ | FE `provisionCardProfile` → Agent `handleProvision` kiểm tra quyền và chủ thẻ → `CardClient.provisionProfile` xác thực PUK → applet mã hóa/lưu → đọc lại đối chiếu → toast thành công |
| Ảnh tùy chọn | FE `portrait.js`/`PortraitPicker.jsx`: JPG/PNG giải mã thật, tối đa 5 MB; cắt 3:4, resize150×200, JPEG≤8192 byte. Agent `PortraitData` giải mã kiểm tra lại; không chọn ảnh mới khi cập nhật thì giữ ảnh cũ |
| Truyền ảnh | Gói gồm độ dài hồ sơ2 + hồ sơ≤240 + độ dài ảnh2 + JPEG≤8192, tối đa8436 byte. BEGIN tổng độ dài + SHA-256 → WRITE từng khối220 byte có offset → COMMIT → READ theo offset/count |
| Bộ nhớ ảnh | `PortraitStore`: hai bank persistent 8448 byte/bank, IV và metadata riêng, tái sử dụng khi thay ảnh. Chỉ ciphertext vào bank; hash, giới hạn và JPEG hợp lệ mới đổi bank trong transaction. Thiếu khối/mất kết nối không công nhận ảnh mới |
| Đọc hồ sơ | FE `readCardProfile` → Agent `handleReadProfile` kiểm tra quyền → VERIFY PIN → đọc/giải mã hồ sơ và ảnh → UI; hồ sơ không có ảnh vẫn đọc được |
| Cấp thẻ | FE `enrollCard`: người nhận chưa có thẻ hoạt động, mã hồ sơ trùng username → đọc đúng danh tính → đổi PUK riêng → BE lưu credential, Card ID và public key |

Applet kiểm tra giới hạn và cấu trúc JPEG; giải mã ảnh thực tế thực hiện ở FE/Agent. Hai bank ảnh đã chiếm16.896 byte, chưa tính IV, metadata, hồ sơ, RSA và vault; giới hạn8KiB không có nghĩa thẻ chỉ cần8KiB bộ nhớ. Dung lượng chip thực tế chưa xác minh.

## 6. PIN, PUK, trả kho và cấp lại

| Luồng | Kết quả | Điểm code |
|---|---|---|
| Đổi PIN | PIN hiện tại → bọc lại hộp PIN → giữ dữ liệu/ID/RSA | FE đổi PIN; `CardClient.changePin`; INS40/42 |
| Quên/khóa PIN | Quyền quản trị + PUK → mở DEK bằng hộp PUK → tạo hộp PIN mới và mở khóa PIN | `recoverCardPin`, `handleRecoverPin`, `recoverPin`; INS44/46 |
| Đổi PUK | Quyền quản trị + PUK hiện tại → bọc lại hộp PUK; PIN giữ nguyên | `changeCardPuk`, `handleChangePuk`, `changePuk`; INS44/48 |
| Trả kho | Thu hồi liên kết và phiên BE; chưa xóa hồ sơ, chưa đổi khóa. Trạng thái RETURNED chờ xử lý | `CardAgentController` endpoint return |
| Xóa và cấp lại | Preflight quyền/PIN/PUK trước khi thu hồi → BE thu hồi → reset → ID/RSA/DEK mới, xóa hồ sơ/ảnh → nạp người nhận → enrollment challenge + ký proof-of-possession → BE đăng ký khóa mới | `reprovisionCard`, `validateReset`, `resetCard`; applet INS50; `SmartCardReprovisionService.enrollmentChallenge/reprovision` |

Một người có tối đa một thẻ hoạt động. Không nạp B đè hồ sơ A khi thẻ vẫn gán A; phải xóa/cấp lại. PIN và PUK có5 lượt thử. PIN bị khóa có thể phục hồi bằng PUK; PUK bị khóa không có luồng tự mở khóa bằng PUK đó.

Reset và BE không nằm trong một transaction chung. Mất phản hồi: làm mới/đối chiếu thẻ, dùng nhật ký reset và trạng thái thực tế; không tự lặp reset. `retryReprovision` tiếp tục phần đăng ký/nạp còn thiếu, không sinh khóa mới lần nữa.

## 7. APDU cần nhớ

SELECT AID `F04B4D4149445001` trước phiên; lệnh nghiệp vụ dùng CLA80, P1=P2=0. Cấu trúc: `CLA INS P1 P2 [Lc Data] [Le]`; phản hồi: `Data SW1 SW2`.

| INS hex | Chức năng | Điều kiện |
|---|---|---|
| 10 / 20 / 21 | Card ID / modulus / exponent RSA | Đã SELECT |
| 40 / 42 | Xác thực / đổi PIN | 42 cần PIN đã xác thực |
| 44 / 46 / 48 | Xác thực PUK / phục hồi PIN / đổi PUK | 46/48 cần PUK đã xác thực |
| 30 | Ký challenge | PIN đã xác thực |
| 50 | Reset và sinh lại danh tính | PUK hợp lệ; Agent yêu cầu BE đã thu hồi |
| 52 / 54 | Ghi hồ sơ nhỏ / đọc hồ sơ | Ghi cần PUK; đọc cần vault đã mở bằng PIN/PUK, API đọc yêu cầu PIN |
| 60 / 62 / 64 / 66 / 68 | INFO / BEGIN / WRITE / COMMIT / READ gói ảnh | BEGIN cần PUK; WRITE nối tiếp đúng offset; READ cần vault mở |
| 56 / 58 | Phiên bản vault / đóng phiên | 58 xóa khóa rõ và trạng thái xác thực |

SW chính: `9000` thành công; `63Cx` sai PIN/PUK, còn x lượt; `6982` chưa xác thực; `6984` dữ liệu/vault không hợp lệ; `6985` trạng thái truyền không hợp lệ; `6A84` thiếu bộ nhớ; `6A82` thiếu applet; `6D00` lệnh chưa hỗ trợ. `CardOperationException.fromStatusWord` đổi SW thành mã lỗi HTTP/UI, không tự retry VERIFY.

## 8. Quyền, toast và vận hành

`Agent.handleLocked`: Host/Origin → đúng route/method/header → BE `agent-view` → kiểm tra chủ thẻ/quyền → APDU. Hồ sơ trên thẻ không tự cấp quyền. Quản lý danh sách và ghi thẻ là quyền khác nhau; biết PUK không thay thế quyền quản trị.

`ApiError`/`AgentError` → `formatError` + `errors.json` → `App.run` → `Notification`. Lỗi hiện trên dialog nếu đang mở; nút nạp bị khóa khi đang xử lý. PIN/PUK sai có số lượt còn lại; mất phản hồi đổi khóa/reset có cảnh báo kết quả chưa xác định; không dùng raw exception làm toast.

Build/chạy, nâng CAP và thuật toán chi tiết: [PIN_PUK_ORACLE_LIFECYCLE.md](PIN_PUK_ORACLE_LIFECYCLE.md). Kết quả lượt1.096 ca và soát toast: [TOAST_FLOW_REVIEW.md](TOAST_FLOW_REVIEW.md). Chưa xác nhận native Oracle do lỗi `Illegal System DLL Relocation`; MOCK và runtime thay thế không thay thế kiểm thử Oracle/chip thật.
