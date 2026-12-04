# Luồng thẻ SmartCard: mã nguồn, thuật toán và vận hành

> Cập nhật 04/12/2026: luồng ảnh chân dung, APDU theo khối, bộ nhớ và kiểm chứng nằm tại [PORTRAIT_ON_CARD.md](PORTRAIT_ON_CARD.md). Agent hiện kiểm tra quyền thẻ với BE; MOCK có snapshot persistent. Các mục bên dưới được bổ sung theo thay đổi này.

Đối chiếu mã nguồn ngày **03/12/2026** trong `D:\ATBM-SYSTEM\backend`.

Tài liệu mô tả hành vi đang có trong code. Việc source hỗ trợ một chức năng không đồng nghĩa container đang chạy hoặc applet đã cài trên Oracle đã được cập nhật. Sau khi sửa BE/FE cần build lại; sau khi sửa applet cần build CAP và cài đúng phiên bản.

## 1. Bản đồ hệ thống

```mermaid
flowchart TD
    UI["Web: main.jsx"] --> HTTP["HTTP client: localCardAgent.js"]
    HTTP --> Bridge["Agent: LocalBridgeServer.java"]
    Bridge --> Client["Lệnh APDU: CardClient.java"]
    Client --> Mock["MOCK: InMemorySimulatorTransport.java"]
    Client --> Oracle["Oracle: SimulatorTransport.java"]
    Client --> Physical["Đầu đọc thật: PcscTransport.java"]
    Oracle --> Applet["Java Card: IdentityApplet.java"]
    Physical --> Applet
    UI --> BE["BE: đăng ký, xác minh và thu hồi"]
    BE --> DB["MySQL: tài khoản và lịch sử"]
```

| Thành phần | Chạy ở đâu | Trách nhiệm |
|---|---|---|
| FE | Trình duyệt, web được phục vụ qua cổng `8787` | Nhận thao tác, gọi agent và BE, hiển thị kết quả. |
| Local Card Agent | Windows, `127.0.0.1:18787` | Nhận HTTP, kiểm tra đầu vào, tạo APDU và giao tiếp thẻ. |
| MOCK | Trong tiến trình Java của agent | Mô phỏng applet và bộ nhớ thẻ, thực hiện AES/RSA bằng Java. |
| Oracle Simulator | Tiến trình riêng, cấu hình mặc định `127.0.0.1:9025` | Chạy applet Java Card đã cài; agent nối qua Oracle Socket Provider. |
| Thẻ thật | Trong chip, nối qua đầu đọc PC/SC | Chạy applet được cài trên chip. |
| BE | Docker, cổng host hiện được override thành `18080` | Phân quyền, đăng ký khóa công khai, challenge, xác minh chữ ký và quản lý phiên. |
| MySQL | Docker | Lưu credential, khóa công khai, challenge, trạng thái và lịch sử. |

**Quan trọng:** MOCK không thực thi file `IdentityApplet.java`. MOCK là một bản mô phỏng riêng bằng `InMemorySimulatorTransport.java`; hai bản phải được đối chiếu khi thêm chức năng.

## 2. Mở file nào để đọc code?

Các đường dẫn dưới đây tương đối với chính file Markdown này, có thể bấm mở trong trình xem Markdown hỗ trợ liên kết file.

| Ký hiệu | File | Hàm/điểm cần đọc |
|---|---|---|
| UI | [main.jsx](../SmartCard-FE/src/web/main.jsx) | `readCard`, `requireCurrentCard`, `provisionCardProfile`, `readCardProfile`, `enrollCard`, `cardSignIn`, `reprovisionCard`, `doReprovision`, `retryReprovision`, `loadCardRecords`. |
| HTTP client | [localCardAgent.js](../SmartCard-FE/src/web/localCardAgent.js) | `request`; các phương thức của `agent`: `health`, `identity`, `sign`, `changePin`, `reset`, `provision`, `profile`. |
| Chọn transport | [Main.java](../kma-card-agent/src/main/java/vn/kma/agent/Main.java) | `main`, `createTransport`. |
| Cấu hình | [agent.properties](../kma-card-agent/agent.properties), [AgentConfig.java](../kma-card-agent/src/main/java/vn/kma/agent/AgentConfig.java) | `load`, `getProp`; biến môi trường được ưu tiên hơn file cấu hình. |
| HTTP server | [LocalBridgeServer.java](../kma-card-agent/src/main/java/vn/kma/agent/LocalBridgeServer.java) | Đăng ký endpoint trong constructor; `handleRequest`, `handleHealth`, `handleIdentity`, `handleSign`, `handleChangePin`, `handleReset`, `handleProvision`, `handleReadProfile`. |
| APDU client | [CardClient.java](../kma-card-agent/src/main/java/vn/kma/agent/CardClient.java) | `readIdentity`, `signChallenge`, `changePin`, `resetCard`, `provisionProfile`, `readProfile`, `selectApplet`, `sendAndExpectOk`, `encodeProfilePayload`, `sha256Hex`. |
| MOCK | [InMemorySimulatorTransport.java](../kma-card-agent/src/main/java/vn/kma/agent/InMemorySimulatorTransport.java) | `transmit`, `regenerateIdentityAndKeys`, `handleVerifyPin`, `handleVerifyAdminPuk`, `handleSign`, `handleChangePin`, `handleResetAndRekey`, `handleWriteProfile`, `handleReadProfile`. |
| Oracle transport | [SimulatorTransport.java](../kma-card-agent/src/main/java/vn/kma/agent/SimulatorTransport.java) | `isCardPresent`, `connect`, `transmit`, `disconnect`, `registerSocketProvider`. |
| PC/SC transport | [PcscTransport.java](../kma-card-agent/src/main/java/vn/kma/agent/PcscTransport.java) | `findTerminalWithCard`, `isCardPresent`, `connect`, `transmit`, `disconnect`. |
| Java Card applet | [IdentityApplet.java](../SmartCard-FE/card-applet/src/kma/idp/card/IdentityApplet.java) | Constructor, `install`, `process`, `receive`, `send`, `deselect`. Các thao tác được phân nhánh theo INS trong `process`. |
| Gán/thu hồi | [AccountController.java](../SmartCard-BE/src/main/java/vn/kma/idp/account/controller/AccountController.java), [AccountService.java](../SmartCard-BE/src/main/java/vn/kma/idp/account/service/AccountService.java) | `enroll`, `revokeCredential`, `revokeAll`. |
| Kiểm tra tài khoản/thẻ | [AccountRepository.java](../SmartCard-BE/src/main/java/vn/kma/idp/account/repository/AccountRepository.java) | `lockAccount`, `hasActiveSmartCard`, `requireUnusedCard`, `revokeCredential`, `revokeCard`. |
| Cấp lại thẻ | [SmartCardManagementController.java](../SmartCard-BE/src/main/java/vn/kma/idp/credential/controller/SmartCardManagementController.java), [SmartCardReprovisionService.java](../SmartCard-BE/src/main/java/vn/kma/idp/credential/service/SmartCardReprovisionService.java) | `lookup`, `enrollmentChallenge`, `reprovision`, `revokeActiveCard`, `fingerprintOf`. |
| Challenge cấp lại | [SmartCardEnrollmentChallengeRepository.java](../SmartCard-BE/src/main/java/vn/kma/idp/credential/repository/SmartCardEnrollmentChallengeRepository.java) | `findByIdForUpdate`, `markConsumed`. |
| Đăng nhập | [AuthController.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/controller/AuthController.java), [AuthService.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/service/AuthService.java) | `challenge`, `verify`, `createSession`. |
| Truy vấn xác thực | [AuthRepository.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/repository/AuthRepository.java) | `findCardForAccount`, `findChallengeWithCard`, `consumeChallenge`, `recordCredentialUse`, `isSessionActive`. |
| MFA sau khi ký | [MfaService.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/service/MfaService.java) | `afterPrimary`, `verify`. |
| Thẻ/lịch sử | [CardManagementController.java](../SmartCard-BE/src/main/java/vn/kma/idp/credential/controller/CardManagementController.java), [CardManagementService.java](../SmartCard-BE/src/main/java/vn/kma/idp/credential/service/CardManagementService.java), [CardManagementRepository.java](../SmartCard-BE/src/main/java/vn/kma/idp/credential/repository/CardManagementRepository.java) | Controller `cards`, `history`; service `list`; repository `cards`, `history`. |
| Phân quyền BE | [AccessService.java](../SmartCard-BE/src/main/java/vn/kma/idp/security/AccessService.java) | `require`, `requireAccount`. |
| Thông báo lỗi FE | [errors.json](../SmartCard-FE/src/web/errors.json), [errorMessages.js](../SmartCard-FE/src/web/errorMessages.js) | Mã lỗi và `formatError`. |

## 3. Thuật toán nào dùng vào việc gì?

| Thuật toán/cơ chế | Dùng cho | Nơi thực hiện | Không dùng cho |
|---|---|---|---|
| AES-128-CBC | Mã hóa hồ sơ trước khi lưu; giải mã khi đọc | MOCK: `handleWriteProfile`, `handleReadProfile`; applet: `process`, INS `52`/`54` | Không phải thuật toán đăng nhập, không mã hóa toàn bộ request HTTP. |
| Padding theo khối AES | Đưa dữ liệu về bội số 16 byte | MOCK: `AES/CBC/PKCS5Padding`; applet: tự thêm/bỏ padding rồi dùng `ALG_AES_BLOCK_128_CBC_NOPAD` | Base64 không thay thế padding mật mã này. |
| RSA-2048 | Sinh cặp khóa, dùng khóa riêng để ký | MOCK: `regenerateIdentityAndKeys`; applet: constructor `KeyPair` và `genKeyPair` | Không dùng RSA để mã hóa hồ sơ. |
| SHA-256 kết hợp RSA PKCS#1 v1.5 | Ký challenge, xác minh bằng khóa công khai | Java: `Signature.getInstance("SHA256withRSA")`; applet: `ALG_RSA_SHA_256_PKCS1`; BE: `AuthService.verify`, `SmartCardReprovisionService.reprovision` | Không giải mã chữ ký để lấy lại challenge; BE đã giữ challenge gốc. |
| SHA-256 fingerprint | Tạo dấu vân tay khóa công khai để đối chiếu | `CardClient.sha256Hex` trên DER SPKI; `SmartCardReprovisionService.fingerprintOf` | Fingerprint không phải khóa riêng hay chữ ký. |
| SHA-256 lưu challenge | Lưu trường hash phục vụ bản ghi challenge | `AuthService.challenge` gọi `hash(payload)`; bước verify hiện dùng `challenge_payload` gốc | Không thay thế bước xác minh RSA. |
| Sinh ngẫu nhiên an toàn | Khóa AES, IV, Card ID, cặp RSA và nonce challenge | Java `SecureRandom`, `KeyPairGenerator`; Java Card `RandomData.ALG_SECURE_RANDOM`, `genKeyPair` | Card ID là định danh, không phải mật khẩu. |
| PIN/PUK và bộ đếm thử sai | Cho phép ký, đổi PIN, ghi hồ sơ, reset | MOCK: các hàm kiểm tra và bộ đếm; applet: `OwnerPIN` | PIN/PUK không phải khóa AES, không dùng trực tiếp làm khóa RSA. |
| Base64, HEX, UTF-8, DER SPKI | Biểu diễn/chuyển đổi dữ liệu | FE, `CardClient`, BE | Đây là mã hóa biểu diễn, không có tác dụng giữ bí mật. |

SHA-256 trong `SHA256withRSA` được thư viện thực hiện trên bytes challenge. Không băm thủ công challenge trước rồi gọi tiếp `SHA256withRSA` nếu muốn giữ đúng giao thức hiện tại.

## 4. Chọn MOCK, Oracle hay thẻ thật

`Main.main()` đọc cấu hình rồi gọi `createTransport()`:

| `agent.transport` | Đối tượng được tạo | Điều kiện |
|---|---|---|
| `MOCK` | `InMemorySimulatorTransport` | Không cần Oracle hoặc đầu đọc. Thẻ được sinh trong RAM khi agent khởi động. |
| `SIMULATOR` | `SimulatorTransport` | Oracle chạy, socket provider được nạp, đúng cổng, có applet với AID tương ứng. |
| `PCSC` | `PcscTransport` | Đầu đọc, driver, thẻ và applet phù hợp. |

Cấu hình source tại thời điểm viết: `MOCK`, cổng `18787`, AID `F04B4D4149445001`.

MOCK báo `transportMode: MOCK` nhưng `transport: SIMULATOR` trên API. Đây là cách code biểu diễn thẻ giả lập cho BE; không có nghĩa Oracle đang chạy.

Build/run agent: [build.ps1](../kma-card-agent/build.ps1), [run.ps1](../kma-card-agent/run.ps1). Build/cài applet: [build.ps1](../SmartCard-FE/card-applet/build.ps1), [install-simulator.ps1](../SmartCard-FE/card-applet/install-simulator.ps1), [InstallApplet.java](../SmartCard-FE/card-applet/tools/InstallApplet.java).

## 5. Luồng kiểm tra agent và đọc định danh thẻ

### 5.1 Kiểm tra sức khỏe

`agent.health()` gọi `GET /health` → `LocalBridgeServer.handleHealth()` → `CardClient.isCardPresent()` → transport `isCardPresent()`.

| Kết quả | Ý nghĩa |
|---|---|
| Không gọi được HTTP `18787` | Agent chưa chạy hoặc trình duyệt/kết nối đang chặn. |
| Agent `UP`, `cardPresent=false` | Agent sống nhưng transport chưa thấy thẻ/simulator. Đây là nguyên nhân toast “Chưa có thẻ hoặc đầu đọc sẵn sàng”. |
| Agent `UP`, `cardPresent=true` | Đã thấy thẻ ở mức transport; vẫn phải SELECT applet và đọc thông tin để biết applet/giao thức phù hợp. |

`cardPresent=true` không xác nhận thẻ đã được gán tài khoản trên BE.

### 5.2 Đọc Card ID, khóa công khai và fingerprint

1. UI `readCard()` gọi `agent.identity(transport)`.
2. HTTP `GET /card/identity` → `handleIdentity()` → `CardClient.readIdentity()`.
3. `selectApplet()` gửi SELECT theo AID cấu hình.
4. `readIdentityConnected()` gửi INS `10`, `20`, `21` để lấy Card ID, RSA modulus và exponent.
5. Agent dựng public key DER SPKI bằng `encodeRsaSpkiDer()`, chuyển Base64 và tính fingerprint SHA-256.
6. FE hiển thị Card ID và fingerprint để người cấp thẻ đối chiếu.

Khóa riêng RSA không nằm trong response này. BE chỉ cần khóa công khai để xác minh chữ ký về sau.

## 6. Luồng nạp hồ sơ và mã hóa AES

**Mục đích:** lưu mã người dùng, họ tên, đơn vị và thời điểm cấp ở phía thẻ. Luồng này không tự đăng ký quyền đăng nhập trên BE.

```mermaid
sequenceDiagram
    participant U as Web
    participant A as Agent HTTP
    participant C as CardClient
    participant T as Thẻ hoặc MOCK
    U->>A: POST /card/provision, hồ sơ và PUK
    A->>C: provisionProfile()
    C->>T: SELECT applet
    C->>T: INS 44, kiểm tra PUK
    T-->>C: Thành công hoặc lỗi PUK
    C->>T: INS 52, hồ sơ UTF-8
    Note over T: IV ngẫu nhiên, AES-128-CBC, lưu bản mã
    C->>T: INS 54, đọc lại hồ sơ
    Note over T: Giải mã AES và bỏ padding
    T-->>C: Hồ sơ rõ
    C-->>A: UserProfile
    A-->>U: Hiển thị dữ liệu đã ghi
```

### 6.1 Đường đi qua file/hàm

| Bước | File/hàm | Xử lý |
|---|---|---|
| Nhập liệu | UI `provisionCardProfile()` | Thu thập `userCode`, `fullName`, `orgUnit`, `adminPuk`; ghi `issuedAt`. |
| Chống đổi nhầm thẻ | UI `requireCurrentCard()` | Đọc lại định danh, đối chiếu với thẻ đã chọn. |
| Gửi HTTP | HTTP client `agent.provision()` | Gọi `/card/provision` trên loopback. |
| Nhận request | Agent `handleProvision()` | Chuẩn hóa dữ liệu, chuyển PUK thành `char[]`, gọi card client. |
| Đóng gói | `CardClient.encodeProfilePayload()` | Tạo UTF-8 dạng `userCode|fullName|orgUnit|issuedAt`; giới hạn 240 byte sau mã hóa UTF-8. |
| Xác nhận PUK và ghi | `CardClient.provisionProfile()` | SELECT → `44` → `52` → đọc lại bằng `54`. |
| Mã hóa trong MOCK | `handleWriteProfile()` | Kiểm tra đã xác minh PUK, sinh IV 16 byte, AES-CBC với khóa AES 16 byte, lưu `userProfile` là ciphertext và `profileIv`. |
| Mã hóa trong applet | `IdentityApplet.process()`, `case 0x52` | Kiểm tra `adminPuk.isValidated()`, tự padding, AES-CBC, dùng hai vùng lưu và transaction đổi vùng hiện hành. |

Ví dụ hồ sơ trước khi mã hóa: `SV001|Nguyễn Văn A|ATTT|2026-12-03T14:00:00Z`.

AES dùng khóa ngẫu nhiên riêng của thẻ, **không lấy PUK làm khóa AES**. PUK chỉ cho phép thực hiện thao tác ghi.

### 6.2 Vì sao đọc lại vẫn thấy đúng dữ liệu?

`readCardProfile()` → `agent.profile()` → `GET /card/profile` → `handleReadProfile()` → `CardClient.readProfile()` → INS `54`.

- MOCK: `handleReadProfile()` giải mã bằng `profileKey` và `profileIv`.
- Applet: `process`, `case 0x54`, giải mã từ vùng hồ sơ hiện hành và bỏ padding.
- `CardClient.readProfileConnected()` chuyển bytes thành UTF-8, tách dấu `|` và tạo `UserProfile`.

Dữ liệu lưu trên thẻ là bản mã; dữ liệu trả về để UI hiển thị là bản rõ. AES ở đây bảo vệ dữ liệu khi lưu, không phải mã hóa đầu cuối toàn bộ đường truyền. Endpoint đọc hồ sơ hiện không yêu cầu PIN/PUK; lớp agent vẫn kiểm tra request theo cấu hình của nó.

## 7. Luồng gán thẻ lần đầu cho tài khoản

**Mục đích:** BE ghi nhận “tài khoản này được đăng nhập bằng khóa riêng tương ứng với public key này”.

1. UI `enrollCard()` tải danh sách tài khoản và yêu cầu chọn người nhận.
2. Đọc lại thẻ để tránh đổi thẻ giữa lúc mở form và bấm xác nhận.
3. Gọi `POST /api/v1/accounts/{id}/smart-cards` với `cardIdentifier`, `publicKeySpki`, `transport`.
4. `AccountController.enroll()` gọi `AccessService.requireAccount(..., "credential.manage", id)`.
5. `AccountService.enroll()` khóa bản ghi tài khoản, kiểm tra trạng thái, transport và public key RSA.
6. `AccountRepository.hasActiveSmartCard()` chặn tài khoản đã có thẻ ACTIVE; `requireUnusedCard()` chặn Card ID đã đăng ký hoặc đã thu hồi.
7. Ghi `credential` và `smart_card_credential`, kích hoạt tài khoản qua `activateAccount()`, ghi audit.

Không dùng AES trong giao dịch đăng ký này. BE nhận public key, không nhận khóa riêng hoặc khóa AES.

**Giới hạn hiện tại:** API gán lần đầu kiểm tra cấu trúc public key nhưng chưa yêu cầu chữ ký proof-of-possession. Luồng cấp lại ở mục 10 có thêm bước đó. Không nhầm hai mức kiểm tra.

## 8. Luồng đăng nhập bằng thẻ và chữ ký RSA

```mermaid
sequenceDiagram
    participant U as Web
    participant B as Backend
    participant A as Agent
    participant T as Thẻ hoặc MOCK
    U->>A: Đọc Card ID và public key
    A-->>U: Định danh thẻ
    U->>B: username và Card ID
    B->>B: Kiểm tra thẻ ACTIVE thuộc tài khoản
    B->>B: Tạo nonce, lưu challenge có hạn 60 giây
    B-->>U: challengeId và payload Base64
    U->>A: payload và PIN
    A->>T: INS 40, xác minh PIN
    A->>T: INS 30, bytes challenge
    T->>T: SHA-256 và ký RSA bằng private key
    T-->>A: Chữ ký 256 byte
    A-->>U: Chữ ký Base64
    U->>B: challengeId và chữ ký
    B->>B: Kiểm tra thời hạn, trạng thái, chữ ký và dùng một lần
    B-->>U: Phiên đăng nhập hoặc bước MFA tiếp theo
```

### 8.1 Tạo challenge ở BE

UI `cardSignIn()` gọi `AuthController.challenge()` → `AuthService.challenge()`.

- `AuthRepository.findCardForAccount()` yêu cầu credential và thẻ đều ACTIVE, chưa hết hạn và thuộc đúng tài khoản.
- Payload là prefix `KMA-IDP-SMARTCARD-AUTH-V1:` nối với 32 byte nonce ngẫu nhiên.
- BE lưu vào `smart_card_challenge`, có thời hạn 60 giây và trạng thái tiêu thụ một lần.
- Base64 chỉ để truyền bytes qua JSON.

### 8.2 Thẻ ký challenge

`agent.sign()` → `handleSign()` → `CardClient.signChallenge()`:

1. Decode Base64, kiểm tra payload dài 32–100 byte.
2. SELECT applet, gửi `40` để xác minh PIN.
3. Gửi `30` chứa **bytes challenge gốc**, không phải chuỗi Base64.
4. MOCK `handleSign()` dùng `SHA256withRSA`; applet `case 0x30` dùng `ALG_RSA_SHA_256_PKCS1` và `keys.getPrivate()`.
5. Agent yêu cầu chữ ký RSA-2048 dài 256 byte, chuyển Base64 và trả về FE.

### 8.3 BE xác minh

FE gọi `/api/v1/auth/smart-card/verify` → `AuthService.verify()`:

- Challenge còn hạn, chưa dùng; tài khoản/thẻ/credential vẫn hợp lệ.
- Đọc public key đã đăng ký; dùng `Signature.getInstance("SHA256withRSA")` xác minh chữ ký trên challenge gốc đã lưu.
- `AuthRepository.consumeChallenge()` cập nhật có điều kiện để chống dùng lại challenge, kể cả yêu cầu đồng thời.
- Ghi lần sử dụng credential và chuyển sang `MfaService.afterPrimary(..., "SMART_CARD")`.
- Có thể còn yêu cầu TOTP, thiết lập MFA hoặc điều kiện WebAuthn theo chính sách; chữ ký đúng chưa luôn đồng nghĩa đã cấp access token ngay.

**Không gửi private key, PIN hay PUK lên BE trong luồng này.** Với `REQUEST_BODY`, PIN có đi qua trình duyệt và HTTP loopback tới agent. `NATIVE_DIALOG` có cơ chế nhập tại agent; không nên mặc định cho rằng mọi form UI hiện tại đều chuyển sang nhập native.

## 9. Luồng đổi PIN

UI form “Đổi PIN” → `agent.changePin()` → `/card/change-pin` → `handleChangePin()` → `CardClient.changePin()`.

Thứ tự APDU: SELECT → `40` kiểm tra PIN hiện tại → `42` cập nhật PIN mới.

| Điều kiện/hành vi | MOCK | Applet |
|---|---|---|
| PIN gửi từ client | 6–12 chữ số | Agent kiểm tra trước khi gửi; applet kiểm tra theo nhánh lệnh. |
| Kiểm tra PIN | `handleVerifyPin()` | `OwnerPIN.check()` trong `case 0x40`. |
| Đổi PIN | `handleChangePin()` | `pin.update()` trong `case 0x42`. |
| Giới hạn thử sai | 5 lần | `OwnerPIN` được cấu hình 5 lần. |
| Tác động | Không đổi Card ID, RSA key hoặc hồ sơ | Không đổi Card ID, RSA key hoặc hồ sơ. |

Không dùng AES để thực hiện đổi PIN. Đây là xác minh bí mật và cập nhật trạng thái thẻ. Agent xóa các mảng tạm chứa PIN/PUK trong `finally`; không có nghĩa bản PIN/PUK mà thẻ phải giữ để kiểm tra cũng bị xóa sau mỗi thao tác.

## 10. Luồng reset, nạp lại và thay thẻ

### 10.1 Phần reset trên MOCK

`reprovisionCard()` đọc thẻ và gọi BE `lookup()` để biết đang gán cho ai. Sau khi người dùng xác nhận:

1. `agent.reset()` → `/card/reset` → `handleReset()` → `CardClient.resetCard()`.
2. SELECT → `44` xác minh PUK → `50` reset và re-key.
3. MOCK `handleResetAndRekey()` xóa hồ sơ, sinh lại khóa AES, Card ID, cặp RSA; đặt PIN mới và khôi phục số lần thử PIN.
4. FE giữ `pendingReprovision` để có thể tiếp tục nếu bước sau thất bại.
5. `agent.provision()` nạp hồ sơ mới, mã hóa AES như mục 6.

**Reset và đổi PIN khác nhau:** reset thay cả danh tính mật mã của thẻ; đổi PIN giữ nguyên danh tính.

### 10.2 Đồng bộ thẻ mới lên BE với proof-of-possession

```mermaid
flowchart TD
    R["Reset thẻ bằng PUK"] --> N["Card ID, AES key và RSA key mới"]
    N --> P["Nạp hồ sơ bằng AES"]
    P --> C["BE tạo enrollment challenge"]
    C --> S["Thẻ mới ký bằng PIN mới"]
    S --> V{"BE xác minh chữ ký"}
    V -->|"Đúng"| TX["Giao dịch thay thẻ"]
    TX --> OLD["Thu hồi thẻ và phiên cũ"]
    OLD --> NEW["Kích hoạt credential thẻ mới"]
    V -->|"Lỗi"| RETRY["Giữ trạng thái chờ đồng bộ"]
    RETRY --> C
```

UI `doReprovision()` thực hiện:

| Bước | API/hàm | Chi tiết |
|---|---|---|
| Lấy challenge | `POST .../smart-cards/enrollment-challenge` → `enrollmentChallenge()` | Kiểm tra quyền, tài khoản, transport, public key và xung đột thẻ. |
| Ràng buộc challenge | `SmartCardReprovisionService.enrollmentChallenge()` | Prefix `KMA-IDP-SMARTCARD-ENROLL-V1:` + 32 byte nonce; thời hạn 60 giây; gắn với admin, tài khoản đích, Card ID, fingerprint và transport. |
| Chứng minh giữ private key | `agent.sign()` → `signChallenge()` | Dùng PIN mới để ký payload bằng khóa RSA riêng mới. |
| Xác nhận | `POST .../smart-cards/reprovision` → `reprovision()` | Khóa challenge, kiểm tra binding/thời hạn/chưa dùng; xác minh RSA. |
| Thay thẻ nguyên tử | `reprovision()`, `revokeActiveCard()` | Khóa tài khoản; kiểm tra Card ID mới; thu hồi các thẻ ACTIVE hiện có của tài khoản; thu hồi session/refresh token cũ; ghi credential và thẻ mới, audit. |

`oldCardIdentifier` không còn là nguồn duy nhất để biết thẻ nào phải thu hồi. BE tự tìm thẻ ACTIVE theo tài khoản, nên mất thẻ cũ hoặc bỏ trống trường này vẫn không để lại hai thẻ hoạt động.

Các thay đổi BE trong giao dịch được rollback nếu giao dịch thất bại. **Reset thẻ và ghi MySQL là hai hệ thống khác nhau, không có transaction chung:** BE rollback không khôi phục lại khóa đã bị reset ở thẻ.

`retryReprovision()` dùng trạng thái chờ trong FE để đọc đúng thẻ mới, nạp tiếp hồ sơ nếu cần, lấy challenge mới rồi thử đồng bộ. Không reset thêm lần nữa khi chỉ cần đồng bộ. Trạng thái chờ hiện nằm trong React state, không phải nhật ký bền vững qua việc tải lại trang.

Luồng gán lần đầu `AccountService.enroll()` có bước kích hoạt tài khoản. Luồng `reprovision()` hiện không có bước `activateAccount()` tương tự; tài khoản còn PENDING cần được xử lý theo luồng kích hoạt/gán phù hợp.

### 10.3 Giới hạn Oracle hiện tại

Source `IdentityApplet.process()` hiện đã bổ sung `case 0x50` để reset/re-key và xóa cả ảnh theo cùng vòng đời hồ sơ. CAP đã build được, nhưng chưa chạy trên Oracle/thẻ thật. Applet đã cài trước đó cần cập nhật rõ ràng; endpoint ở agent không tự cập nhật firmware.

Một applet khác đã cài trên Oracle có thể có hành vi khác; cần xác định đúng AID và source/CAP đã triển khai trước khi kết luận.

## 11. Quy tắc một tài khoản — một thẻ hoạt động

```mermaid
stateDiagram-v2
    [*] --> ChuaCoThe
    ChuaCoThe --> CoTheHoatDong: Gán thẻ
    CoTheHoatDong --> CoTheHoatDong: Cấp thêm bị từ chối
    CoTheHoatDong --> DaThuHoi: Thu hồi thẻ
    DaThuHoi --> CoTheHoatDong: Gán thẻ mới
    CoTheHoatDong --> DangThayThe: Reset hoặc thay thẻ
    DangThayThe --> CoTheHoatDong: BE thu hồi cũ và nhận thẻ mới
```

Sơ đồ biểu diễn trạng thái nghiệp vụ, không phải tất cả đều là giá trị `status` được lưu trong database. “Cấp thêm bị từ chối” không làm thay đổi dữ liệu.

| Ràng buộc | Nơi kiểm soát |
|---|---|
| Tối đa một credential SMART_CARD ACTIVE/tài khoản | `hasActiveSmartCard()` trong luồng gán, khóa tài khoản và unique index tại [V10__one_active_smart_card_per_account.sql](../SmartCard-BE/src/main/resources/db/migration/V10__one_active_smart_card_per_account.sql). |
| Card ID không gán cho hai tài khoản | `requireUnusedCard()`, kiểm tra trong cấp lại, unique `smart_card_credential.card_identifier` trong [V1__idp_baseline.sql](../SmartCard-BE/src/main/resources/db/migration/V1__idp_baseline.sql). |
| Giữ lịch sử | Chuyển credential và thẻ sang REVOKED; không xóa bản ghi cũ. |
| Card ID đã thu hồi | Unique Card ID hiện áp dụng cả lịch sử. Muốn tái sử dụng thẻ vật lý phải reset để có Card ID/khóa mới, không gán lại nguyên ID đã nghỉ. |
| Dữ liệu cũ đã có nhiều thẻ ACTIVE | Migration V10 sẽ thất bại thay vì tự chọn một thẻ để giữ. Cần xác định thẻ hợp lệ trước khi xử lý dữ liệu. |

Các khóa và ràng buộc database bảo vệ cả trường hợp hai yêu cầu cấp thẻ chạy đồng thời; không chỉ phụ thuộc việc UI vô hiệu hóa nút.

## 12. Thu hồi thẻ và xem lịch sử

### 12.1 Thu hồi

Gọi `DELETE /api/v1/accounts/credentials/{id}` → `AccountController.credential()` → `AccountService.revokeCredential()`.

- BE kiểm tra quyền, bảo vệ tài khoản quản trị theo quy tắc hiện có và khóa bản ghi liên quan.
- `AccountRepository.revokeCredential()` đổi trạng thái credential; `revokeCard()` đổi trạng thái thẻ.
- `revokeAll()` thu hồi phiên của tài khoản; audit ghi nhận thao tác.
- Challenge được tạo trước đó vẫn bị `AuthService.verify()` từ chối khi kiểm tra lại trạng thái thẻ/credential.

Thu hồi ở BE không xóa khóa riêng trên thẻ. Nó làm hệ thống không còn chấp nhận khóa đó để đăng nhập. Muốn xóa hồ sơ/sinh lại khóa phía thẻ phải thực hiện reset tương ứng.

### 12.2 Danh sách thẻ và lịch sử

`loadCardRecords()` gọi song song:

- `GET /api/v1/me/smart-cards`.
- `GET /api/v1/me/smart-cards/history`.

Đường đi: `CardManagementController.cards/history()` → `CardManagementService.list()` → `CardManagementRepository.cards/history()` → MySQL.

Đây là đọc dữ liệu của BE, không đọc hồ sơ AES trực tiếp từ thẻ. Mặc định đọc tài khoản đang đăng nhập; đọc tài khoản khác cần quyền theo `AccessService.requireAccount()`. Mỗi trang lấy 50 bản ghi; UI hiện hiển thị nhóm lịch sử tải về.

## 13. Ma trận lệnh APDU

Các lệnh nghiệp vụ dùng CLA `80`, P1/P2 `00`; SELECT applet dùng lệnh ISO `00 A4 04 00` với AID.

| INS | Ý nghĩa | Hàm phía agent | MOCK | Applet Java Card |
|---|---|---|---|---|
| `10` | Đọc Card ID 16 byte | `readIdentityConnected()` | `transmit()`, nhánh đọc Card ID | `process`, `case 0x10`. |
| `20` | Đọc modulus RSA | `readIdentityConnected()` | `transmit()` | `process`, `case 0x20`. |
| `21` | Đọc exponent RSA | `readIdentityConnected()` | `transmit()` | `process`, `case 0x21`. |
| `30` | Ký challenge | `signChallenge()` | `handleSign()` | `process`, `case 0x30`. |
| `40` | Xác minh PIN | `signChallenge()`, `changePin()` | `handleVerifyPin()` | `process`, `case 0x40`. |
| `42` | Đổi PIN sau xác minh | `changePin()` | `handleChangePin()` | `process`, `case 0x42`. |
| `44` | Xác minh PUK | `resetCard()`, `provisionProfile()` | `handleVerifyAdminPuk()` | `process`, `case 0x44`. |
| `50` | Reset và sinh lại khóa | `resetCard()` | `handleResetAndRekey()` | `process`, `case 0x50`; đã bổ sung xóa ảnh và sinh lại khóa. |
| `52` | Ghi hồ sơ, mã hóa AES | `provisionProfile()` | `handleWriteProfile()` | `process`, `case 0x52`. |
| `54` | Đọc và giải mã hồ sơ | `readProfileConnected()` | `handleReadProfile()` | `process`, `case 0x54`. |

`CardClient.sendAndExpectOk()` nhận response APDU, tách dữ liệu và status word; [CardOperationException.java](../kma-card-agent/src/main/java/vn/kma/agent/CardOperationException.java) chuyển lỗi thành dữ liệu mà HTTP/FE có thể diễn giải. Không nên kết luận hai transport giống nhau hoàn toàn chỉ vì cùng nhận một INS; ví dụ cách trả lỗi khi hết lần thử có thể khác.

## 14. Khóa và dữ liệu đang nằm ở đâu?

| Dữ liệu | Nơi giữ | Có gửi lên BE trong luồng thẻ hiện tại không? |
|---|---|---|
| Khóa RSA riêng | MOCK: RAM agent; Java Card: đối tượng private key trong applet | Không. |
| Khóa RSA công khai | Thẻ và bản đăng ký trong `smart_card_credential.public_key_spki` | Có, khi gán/cấp lại. |
| Khóa AES hồ sơ | MOCK: `profileKey`; applet: `AESKey profileKey` | Không. |
| Hồ sơ mã hóa và IV | MOCK: `userProfile`, `profileIv`; applet: các vùng `profile`, `profileBackup`, IV và biến chọn vùng | Không phải payload của API gán/cấp lại; FE đọc lại hồ sơ rõ để hiển thị. |
| PIN | Thẻ/MOCK và dữ liệu nhập tạm thời ở máy trạm | Không gửi BE; chế độ hiện tại `REQUEST_BODY` gửi từ FE tới agent. |
| Admin PUK | Thẻ/MOCK và dữ liệu nhập tạm thời ở máy trạm | Không gửi BE. |
| Challenge và chữ ký | Challenge ở BE; chữ ký đi qua thẻ → agent → FE → BE | Có. Đây không phải khóa riêng. |
| Card ID, trạng thái và lịch sử | Thẻ/agent và database của BE theo từng loại dữ liệu | Có. |

Giá trị lab trong source MOCK: PIN ban đầu `123456`, Admin PUK `99999999`. Source applet hiện cũng khởi tạo hai giá trị này; thẻ/appet đã cài và đã đổi PIN có thể khác. PUK không phải mật khẩu admin web/MySQL.

MOCK hiện lưu snapshot mã hóa AES-GCM tại `kma-card-agent/.local/mock-cards`, dùng khóa cục bộ và quyền truy cập theo chủ sở hữu. Khởi động lại cùng thư mục cấu hình sẽ khôi phục Card ID, khóa, PIN và hồ sơ/ảnh. Không xóa thư mục này nếu muốn giữ thẻ đã đăng ký. Thẻ RAM từ JAR cũ chưa có snapshot không thể tự khôi phục sau khi tiến trình cũ dừng.

## 15. Quyền thao tác và ranh giới kiểm soát

| Thao tác | UI | BE | Phía thẻ/agent |
|---|---|---|---|
| Gán, tra cứu, cấp lại | Quyền `credential.manage` hoặc `idp.manage` theo UI | Controller kiểm tra quyền và tài khoản đích | Cấp lại cần PUK để reset và PIN để ký proof. |
| Nạp hồ sơ | UI kiểm tra quyền quản lý thẻ | Không đi qua BE ở thao tác ghi hồ sơ trực tiếp | PUK cho phép ghi; agent kiểm tra Host/Origin/header. |
| Đọc hồ sơ/định danh | UI thao tác với thẻ đang nối | Không dùng BE để đọc hồ sơ trực tiếp | Không yêu cầu PIN/PUK trong lệnh đọc hiện tại. |
| Đổi PIN | UI yêu cầu PIN hiện tại và PIN mới | Không đi qua BE | Kiểm tra PIN trên thẻ. |
| Thu hồi | UI theo quyền quản lý | BE kiểm tra quyền, cập nhật trạng thái và phiên | Không cần thẻ hiện diện để thu hồi trên BE. |
| Đăng nhập | Chọn tài khoản, thẻ và nhập PIN | Kiểm tra tài khoản, credential, chữ ký và chính sách MFA | Thẻ kiểm tra PIN, ký challenge. |

UI ẩn nút không phải kiểm soát quyền hoàn chỉnh của agent. Agent hiện gọi `AgentBackend.view()` tới BE để xác nhận quyền/quan hệ sở hữu trước khi đọc, ghi hoặc reset; lớp `VirtualCardInventory.resolve()` thực thi quyền trên thẻ được chọn. Nạp hồ sơ/ảnh cần `card.manage` và PUK; đọc thẻ tuân theo quyền sở hữu hoặc `card.inventory.read`. Xem bảng phân quyền cập nhật trong tài liệu ảnh.

## 16. Kiểm soát demo và tìm lỗi theo tầng

### 16.1 Trình tự demo với MOCK

1. Chạy BE/FE/MySQL và agent với `agent.transport=MOCK`.
2. Kiểm tra `/health`: agent UP, mode MOCK, có thẻ.
3. Đọc thẻ: có Card ID, public key và fingerprint.
4. Nạp hồ sơ bằng PUK; đọc lại và đối chiếu.
5. Gán cho tài khoản chưa có thẻ ACTIVE; phân biệt thành công ở BE với thành công ghi hồ sơ.
6. Đăng xuất, đăng nhập bằng thẻ/PIN; hoàn thành MFA nếu chính sách yêu cầu.
7. Đổi PIN; PIN cũ phải thất bại, PIN mới ký được. Không nhập sai liên tiếp đến khóa nếu không chủ đích kiểm thử ca khóa.
8. Thử cấp thêm thẻ cho cùng tài khoản: BE phải từ chối.
9. Cấp lại bằng luồng reset: Card ID/fingerprint đổi, BE chỉ còn một thẻ ACTIVE, thẻ cũ giữ trong lịch sử.
10. Thu hồi credential và xác nhận thẻ bị từ chối đăng nhập.

### 16.2 Điểm đặt breakpoint

| Hiện tượng | Bắt đầu đọc/debug |
|---|---|
| Không gọi được agent | HTTP client `request()`, `run.ps1`, port `18787`, `handleRequest()`. |
| Có agent nhưng không có thẻ | `handleHealth()` → transport `isCardPresent()`; kiểm tra mode và cổng `9025` nếu Oracle. |
| Có thẻ nhưng SELECT lỗi | `CardClient.selectApplet()`, `card.appletAid`, applet đã cài. |
| PUK sai hoặc bị khóa | `handleVerifyAdminPuk()` hoặc `IdentityApplet.process`, `case 44`; xem số lần còn lại. |
| Nạp/đọc hồ sơ sai | `encodeProfilePayload()`, `handleWriteProfile()`, `handleReadProfile()`, applet `52`/`54`; phân biệt giới hạn byte UTF-8 với số ký tự. |
| Gán thẻ bị từ chối | `AccountService.enroll()`, `hasActiveSmartCard()`, `requireUnusedCard()`, mã lỗi của BE. |
| Chữ ký không hợp lệ | `cardSignIn()` → `signChallenge()` → `handleSign()`/applet `30` → `AuthService.verify()`; đối chiếu payload gốc và public key đăng ký. |
| Reset xong nhưng BE chưa nhận | `pendingReprovision`, `retryReprovision()`, `doReprovision()`, `reprovision()`; giữ nguyên thẻ vừa reset. |
| Oracle báo không hỗ trợ reset | Kiểm tra CAP đang cài có phải bản đã hỗ trợ `0x50`/portrait hay không; không đổi sang lỗi PIN/PUK để xử lý. |
| Build BE xong vẫn còn hành vi cũ | Xác nhận container đã được recreate từ image mới và Flyway áp dụng V10. |

### 16.3 Kiểm thử tham chiếu

- [SmartCardAssignmentTest.java](../SmartCard-BE/src/test/java/vn/kma/idp/SmartCardAssignmentTest.java): cấp trùng, thay thẻ không có mã cũ, bảo vệ chủ thẻ khác, giữ lịch sử/thu hồi phiên, ràng buộc DB và cấp đồng thời.
- [IntegrationChecks.java](../SmartCard-BE/src/test/java/vn/kma/idp/IntegrationChecks.java): đăng nhập, challenge, replay, hết hạn, thu hồi và cấp lại.
- [test.ps1 của agent](../kma-card-agent/test.ps1): kiểm tra giao thức/vòng đời MOCK trong mã kiểm thử agent.
- [localCardAgent.test.js](../SmartCard-FE/tests/localCardAgent.test.js): kiểm tra transport và dữ liệu trả về của local bridge.

Các kiểm thử H2/MOCK không chứng minh CAP đã chạy thành công trên Oracle hay thẻ thật. Xác minh transport nào phải thực hiện trên đúng transport đó.
