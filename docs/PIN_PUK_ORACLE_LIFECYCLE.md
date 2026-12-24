# PIN, PUK và kho thẻ Oracle dùng chung cổng

Ngày triển khai: 24/12/2026. Tài liệu mô tả source hiện tại; cập nhật source không tự thay applet đang nằm trong một ảnh thẻ cũ.

## 1. Các thao tác trên UI

| Thao tác | Yêu cầu | Dữ liệu và danh tính |
|---|---|---|
| Đọc hồ sơ/ảnh | Phiên đăng nhập có quyền đọc thẻ đó và PIN đúng | Giữ nguyên |
| Nạp/cập nhật hồ sơ | Quyền quản lý thẻ, quyền truy cập thẻ và PUK đúng | Giữ Card ID, AES lõi và RSA; không cho đổi chủ thẻ đang được gán |
| Đổi PIN | PIN hiện tại | Bọc lại cùng khóa AES; giữ hồ sơ, ảnh và RSA |
| Đặt lại PIN bằng PUK | Quyền quản lý thẻ và PUK đúng | Mở khóa bộ đếm PIN; giữ hồ sơ, ảnh và RSA |
| Đổi PUK | Quyền quản lý thẻ và PUK hiện tại | Thay hộp phục hồi; giữ PIN, dữ liệu và RSA |
| Gỡ và trả kho | Quyền quản lý thẻ | Thu hồi credential và các phiên của chủ thẻ; thẻ chuyển sang chờ làm sạch, chưa xóa dữ liệu |
| Xóa và cấp lại | Thu hồi liên kết cũ trước, quyền quản lý thẻ và PUK đúng | Xóa hồ sơ/ảnh, tạo Card ID, AES và RSA mới, đặt PIN/PUK mới, rồi đăng ký cho người nhận |

Vai trò vận hành toàn kho cần cả `card.manage` và `card.inventory.read`. User thường chỉ thấy thẻ đã gán cho mình. Mã người dùng trong hồ sơ khi cấp thẻ được đối chiếu với tên đăng nhập của người nhận.

Thẻ trắng dùng PIN/PUK bootstrap của môi trường lab: `123456` / `99999999`. Form cấp thẻ tạo PUK mới ngẫu nhiên 16 ký tự và yêu cầu quản trị viên lưu lại. Không dùng PUK bootstrap chung cho các thẻ đã cấp. PUK mới không được gửi vào MySQL hoặc ghi log.

Nếu đang cấp lại thẻ cho chính tài khoản quản trị đang thao tác, bước thu hồi có thể kết thúc phiên đó. Dùng một tài khoản quản trị khác để vận hành cấp lại.

## 2. Khóa lõi và hai hộp khóa

```mermaid
flowchart TD
    PIN["PIN + salt PIN"] --> K1["PBKDF2 → KEK PIN"]
    PUK["PUK + salt PUK"] --> K2["PBKDF2 → KEK phục hồi"]
    K1 --> E1["Hộp PIN: AES-GCM"]
    K2 --> E2["Hộp PUK: AES-GCM"]
    E1 --> DEK["Cùng khóa AES lõi 128 bit"]
    E2 --> DEK
    DEK --> DATA["AES-CBC: hồ sơ và JPEG"]
```

- DEK được sinh ngẫu nhiên; không lấy PIN làm DEK.
- KDF là PBKDF2-HMAC-SHA256, 4096 vòng, salt 16 byte, đầu ra KEK 16 byte. MOCK có kiểm tra đối chiếu với `SecretKeyFactory` của JDK.
- Mỗi hộp có salt 16 byte, nonce GCM 12 byte, DEK đã mã hóa 16 byte và tag 16 byte: tổng 60 byte. Hai hộp có salt/nonce riêng; AAD phân biệt hộp PIN và hộp PUK.
- Trên applet, DEK, KEK và trạng thái KDF chỉ nằm trong đối tượng khóa/buffer transient. SELECT mới, deselect hoặc kết thúc thao tác sẽ xóa khóa mở khỏi phiên. CardClient gửi lệnh CLOSE `58` trước disconnect, kể cả khi đầu đọc vật lý tiếp tục cấp nguồn cho thẻ.
- Đổi PIN và khôi phục PIN chỉ cập nhật hộp PIN. Đổi PUK chỉ cập nhật hộp PUK. OwnerPIN và hộp tương ứng được cập nhật trong cùng transaction.
- Cấu hình KDF này cần được đo trên thẻ thật; không tự thay số vòng trên các snapshot đang dùng mà không có migration định dạng khóa.
- Mã hóa CBC của hồ sơ/ảnh được giữ theo giao thức hiện có. Hai bank được cấp phát khi cài applet. Phần ảnh gửi dở được mã hóa theo từng block trước khi ghi persistent; phần đuôi chưa đủ block nằm trong RAM. Chỉ commit sau khi đủ byte, đúng SHA-256, đúng cấu trúc và kích thước JPEG.
- Factory reset chuẩn bị cặp RSA dự phòng, hai hộp mới và Card ID mới trước khi chuyển trạng thái trong transaction. Hai đối tượng KeyPair được cấp phát sẵn, không tạo thêm đối tượng khóa sau mỗi lần reset.

RSA vẫn là RSA-2048 / SHA256withRSA cho challenge–response. Khôi phục PIN không đổi cặp RSA. BE giữ public key và xác minh challenge có thời hạn, dùng một lần.

## 3. Trạng thái kho và cấp lại

```mermaid
stateDiagram-v2
    [*] --> FREE
    FREE --> ASSIGNED: Đăng ký tài khoản
    ASSIGNED --> RETURNED: Thu hồi liên kết và phiên
    RETURNED --> FREE: PUK hợp lệ và khởi tạo danh tính mới
    FREE --> ASSIGNED: Nạp hồ sơ và đăng ký người nhận
```

`RETURNED` không còn tự sinh khóa hoặc xóa hồ sơ. Đây là thay đổi có chủ đích so với luồng MOCK cũ: admin phải xác thực PUK để làm sạch thẻ.

Một tài khoản có tối đa một credential thẻ ACTIVE. Card ID đã thu hồi không được đăng ký lại; tái sử dụng cùng slot/thẻ phải sinh Card ID và khóa mới. Nạp hồ sơ người B lên thẻ đang gán A bị Agent từ chối trước khi gửi dữ liệu ghi xuống thẻ.

Luồng cấp lại được checkpoint ở UI sau khi reset và sau khi nạp hồ sơ. Thử lại không lưu PIN/PUK trong checkpoint; người vận hành nhập lại bí mật cần thiết. API trả kho idempotent với cùng credential đã trả. Thẻ mới chỉ được công nhận đã cấp khi BE đăng ký thành công, sau bước ký challenge bằng khóa mới.

## 4. Oracle: nhiều file, một simulator đang chạy

Agent ở `127.0.0.1:18787`; Oracle dùng `simulator.port`, mặc định `9025`. Không mở thêm cổng cho từng thẻ.

| Tệp | Vai trò |
|---|---|
| `oracle-simulator/state/card-<slot>.bin` | Ảnh bộ nhớ độc lập của từng thẻ, bao gồm applet và khóa riêng của simulator |
| `oracle-simulator/state/inventory.properties` | Ánh xạ slot ổn định sang Card ID; không chứa PIN/PUK |
| `oracle-simulator/state/inventory.lock` | Ngăn hai Agent cùng quản lý kho |
| `oracle-simulator/state/reset.pending` | Nhật ký reset đã được phép, dùng đối chiếu khi mất response giữa reset và cập nhật index |
| `oracle-simulator/state/managed/process.json` | PID, thời điểm khởi động và đường dẫn ảnh của tiến trình do Agent sở hữu |
| `oracle-simulator/state/managed/*.log` | Log điều phối, cài applet và simulator |
| `card-<slot>.bin.previous` | Một bản ảnh trước lần lưu gần nhất |

Tên slot không phải tên user. Khi cấp lại cùng thẻ, slot và tên file được giữ, Card ID bên trong đổi.

Chuyển A → B:

1. Bridge khóa tuần tự các thao tác thẻ.
2. Gửi tín hiệu dừng bình thường đến đúng tiến trình Oracle do Agent tạo, trong console ẩn riêng của tiến trình đó.
3. Chờ tiến trình dừng và có ảnh output hoàn chỉnh. Đổi ảnh tạm thành ảnh chính; giữ ảnh trước dưới tên `.previous`.
4. Khởi động Oracle với ảnh B trên cùng cổng; kiểm tra Card ID và khả năng applet trước khi trả client cho thao tác.
5. Nếu lưu hoặc đối chiếu thất bại, dừng điều phối và báo lỗi. Không force-kill rồi coi như đã lưu thành công.

Đổi PIN, khôi phục PIN, cập nhật hồ sơ và reset cùng thẻ đang nạp dùng APDU; không cần khởi động lại simulator vì những thao tác này. Riêng reset xong cần chốt snapshot và cập nhật index định danh trước khi công bố thẻ mới; bước chốt này có thể dừng/lưu simulator, lần truy cập sau sẽ nạp lại.

Lần đầu hoặc khi admin quản lý kho không còn thẻ FREE, Agent tạo slot mới, chạy simulator trắng, cài CAP, sinh khóa trên applet, lưu ảnh thành công rồi mới thêm slot vào index. Không sao chép ảnh/khóa của thẻ đã cấp để làm thẻ mới.

Ảnh mặc định cũ `card-image.bin` được giữ và sao chép sang slot `default` khi nhập kho lần đầu. Applet cũ chưa có giao thức khóa v2 được đánh dấu cần cập nhật, không được tự động uninstall. Kho có thể tạo thẻ trắng v2 riêng để tiếp tục cấp phát.

Không chạy `start.ps1` thủ công song song với chế độ kho được quản lý. Agent từ chối dùng cổng của simulator không do mình sở hữu. Các ảnh `.bin` là trạng thái phần mềm nhạy cảm; chúng không mang tính bảo vệ phần cứng như thẻ thật.

## 5. APDU và HTTP thay đổi

| Lệnh | Chức năng |
|---|---|
| `40` | Xác thực PIN và mở hộp PIN |
| `42` | Đổi PIN bằng PIN hiện tại |
| `44` | Xác thực PUK và mở hộp phục hồi |
| `46` | Đặt lại PIN bằng PUK, giữ dữ liệu |
| `48` | Đổi PUK, giữ dữ liệu |
| `50` | Factory reset; payload gồm độ dài PIN, PIN, độ dài PUK mới, PUK mới |
| `56` | Phiên bản giao thức khóa; v2 trả byte `02` |
| `58` | Đóng phiên, xóa khóa transient và trạng thái xác thực PIN/PUK |
| `52` / `54` | Metadata ngắn; lệnh đọc cũng cần phiên đã mở khóa |
| `60`–`68` | Khả năng và truyền hồ sơ/ảnh theo block |

`POST /card/profile` nhận `{pin}` thay cho GET không PIN. Thêm `POST /card/recover-pin` với `{adminPuk,newPin}` và `POST /card/change-puk` với `{adminPuk,newPuk}`. `POST /card/reset` nhận thêm `newPuk`. Không đưa bí mật vào query string.

## 6. File nguồn chính

| Thành phần | File và hàm |
|---|---|
| Vault trên thẻ | `SmartCard-FE/card-applet/src/kma/idp/card/PinKeyVault.java`: `derive`, `unlock`, `stage`, `prepareReset`, `applyReset`, `close` |
| Applet | `IdentityApplet.java`: các nhánh APDU PIN/PUK, reset transaction và kiểm soát khóa |
| Ảnh trên thẻ | `PortraitStore.java`: `write`, `encryptTail`, `commit`, `read` |
| Vault MOCK | `kma-card-agent/src/main/java/vn/kma/agent/PinKeyVault.java` |
| MOCK và migration | `InMemorySimulatorTransport.java`: xác thực, recover/reset, snapshot v2; đọc và chuyển snapshot v1 sang hai hộp |
| APDU client | `CardClient.java`: `readProfile`, `recoverPin`, `changePuk`, `resetCard`, `supportsSecureApplet` |
| Quyền và HTTP | `LocalBridgeServer.java`: kiểm tra quyền trước thao tác, chống đổi chủ hồ sơ đang gán, nhật ký reset |
| Thư mục riêng | `PrivateStorage.java`: dùng chung kiểm soát quyền thư mục snapshot MOCK và Oracle |
| Kho chung | `CardInventory.java`; `VirtualCardInventory.java` cho MOCK; `OracleCardInventory.java` cho Oracle |
| Chạy Oracle | `OracleSimulatorRuntime.java`, `oracle-simulator/runtime-control.ps1`, `SimulatorProcess.cs` |
| BE | `SmartCard-BE/.../credential/controller/CardAgentController.java`: owner trong agent-view, tài khoản đã có thẻ, trả kho idempotent |
| UI | `SmartCard-FE/src/web/main.jsx`, `localCardAgent.js`, `errors.json` |
| Build/cài | `card-applet/build.ps1`, `tools/InstallApplet.java`; giữ tham số `-Port` và yêu cầu `-Replace` rõ ràng khi thay applet |

Các file Java liên quan được format bằng Eclipse JDT với indent 4 space; JS/JSX bằng Prettier. Đã bỏ helper xóa snapshot MOCK tự động và mapping/log helper không dùng trong SimulatorTransport. Không xóa snapshot hoặc dữ liệu người dùng trong lần triển khai source này.

## 7. Build và vận hành

Từ PowerShell tại `D:\ATBM-SYSTEM\backend`:

```powershell
.\SmartCard-FE\card-applet\build.ps1
.\kma-card-agent\build.ps1
docker compose up -d --build backend web
```

Sau đó chạy Agent ở cửa sổ riêng:

```powershell
cd D:\ATBM-SYSTEM\backend\kma-card-agent
.\run.ps1
```

Để dùng kho Oracle, giữ `agent.transport=SIMULATOR` và `simulator.port=9025`. Dừng simulator thủ công hiện có bình thường để lưu ảnh trước khi mở Agent mới. Agent tự khởi động/cài applet cho slot trắng; không cần chạy `oracle-simulator/start.ps1` cùng lúc.

Không tự thay applet cũ vì thay CAP bằng unload/install sẽ mất danh tính và dữ liệu bên trong applet. Giữ ảnh cũ để dự phòng, thu hồi liên kết trên BE và cấp lại trên slot v2 mới. Nếu thực sự muốn thay applet trong ảnh cũ, dùng công cụ cài với `-Replace -Port 9025` trong phiên bảo trì thủ công và thực hiện đăng ký lại; không chạy lệnh này khi Agent đang quản lý simulator.

Nếu `process.json` còn sau một lần Agent bị dừng bất thường, xem `cardName` trong file. Dừng và lưu đúng tiến trình bằng công cụ quản lý trước khi khởi động lại Agent:

```powershell
cd D:\ATBM-SYSTEM\backend\oracle-simulator
.\runtime-control.ps1 -Action Stop -CardName '<cardName-trong-process.json>' -Port 9025
```

Không xóa ảnh cũ hoặc dùng `Stop-Process -Force` để vượt bước lưu. Nếu công cụ báo không có ảnh output hợp lệ, giữ các ảnh/log để xử lý; không tuyên bố chuyển thẻ thành công.

## 8. Kiểm chứng và giới hạn

- FE: 240 kiểm thử Node đạt; Vite build đạt. Luồng gọn hiện tại xem [SMART_CARD_FLOWS.md](SMART_CARD_FLOWS.md); lượt 1.096 ca và soát toast xem [TOAST_FLOW_REVIEW.md](TOAST_FLOW_REVIEW.md). Bộ 100 ca riêng xem [ORACLE_REVIEW_100_CASES.md](ORACLE_REVIEW_100_CASES.md).
- Agent: build Java 21 đạt; kiểm tra phục hồi khóa, lifecycle, phân quyền kho, ảnh, và snapshot qua hai JVM đạt. JPEG đọc lại khớp SHA-256.
- Matrix hiện có: 1096 ca, 0 lỗi, seed `20261224` (MOCK).
- Oracle coordinator: kiểm tra bằng runtime thay thế; A/B/A độc lập, lưu trước khi chuyển, không công bố thẻ khi lưu lỗi, quyền sở hữu và khôi phục index bằng nhật ký reset được kiểm tra.
- Applet: javac và CAP converter đạt; một cảnh báo thiếu export minor trước của package khi build standalone.
- `SimulatorProcess.cs` biên dịch được; các script PowerShell được kiểm tra cú pháp.
- BE biên dịch đạt. Maven test bị chặn bởi cache Surefire 3.5.6 thiếu class phụ thuộc; launcher offline H2/MockMvc chạy trực tiếp đạt 383 bước kiểm tra chức năng BE và 6 kiểm tra gán/cấp lại thẻ hiện có được chạy trực tiếp, đều đạt.
- Chưa xác nhận vận hành trên Oracle thật hoặc thẻ vật lý trong phiên này: ngay `jcsw.exe -h` đã lỗi Windows `Illegal System DLL Relocation`. Đặc biệt cơ chế native dừng/lưu, PBKDF2/GCM trên Oracle và thời gian KDF/bộ nhớ trên chip cần smoke test ở môi trường chạy được simulator/thẻ. Các kiểm tra runtime thay thế không thay cho các bước này.

## 9. Danh sách file trong lượt triển khai

Danh sách gồm cả các file chỉ được format nhất quán. `oracle-simulator/start.ps1` và `card-applet/install-simulator.ps1` có thay đổi sẵn trước lượt này và được giữ nguyên. Phần sửa thêm trong `tools/InstallApplet.java` giữ hỗ trợ cổng và thay applet đã có.

- `SmartCard-BE/src/main/java/vn/kma/idp/credential/controller/CardAgentController.java`
- `SmartCard-FE/card-applet/build.ps1`
- `SmartCard-FE/card-applet/src/kma/idp/card/IdentityApplet.java`
- `SmartCard-FE/card-applet/src/kma/idp/card/PinKeyVault.java`
- `SmartCard-FE/card-applet/src/kma/idp/card/PortraitStore.java`
- `SmartCard-FE/card-applet/tools/InstallApplet.java`
- `SmartCard-FE/src/web/errors.json`
- `SmartCard-FE/src/web/localCardAgent.js`
- `SmartCard-FE/src/web/main.jsx`
- `SmartCard-FE/tests/localCardAgent.test.js`
- `docs/PIN_PUK_ORACLE_LIFECYCLE.md`
- `docs/SMART_CARD_FLOWS.md`
- `kma-card-agent/src/main/java/vn/kma/agent/AgentBackend.java`
- `kma-card-agent/src/main/java/vn/kma/agent/AgentConfig.java`
- `kma-card-agent/src/main/java/vn/kma/agent/CardClient.java`
- `kma-card-agent/src/main/java/vn/kma/agent/CardInventory.java`
- `kma-card-agent/src/main/java/vn/kma/agent/CardOperationException.java`
- `kma-card-agent/src/main/java/vn/kma/agent/CardTransport.java`
- `kma-card-agent/src/main/java/vn/kma/agent/InMemorySimulatorTransport.java`
- `kma-card-agent/src/main/java/vn/kma/agent/JsonUtil.java`
- `kma-card-agent/src/main/java/vn/kma/agent/LocalBridgeServer.java`
- `kma-card-agent/src/main/java/vn/kma/agent/Main.java`
- `kma-card-agent/src/main/java/vn/kma/agent/MockPersistence.java`
- `kma-card-agent/src/main/java/vn/kma/agent/MockPortraitStore.java`
- `kma-card-agent/src/main/java/vn/kma/agent/OracleCardInventory.java`
- `kma-card-agent/src/main/java/vn/kma/agent/OracleSimulatorRuntime.java`
- `kma-card-agent/src/main/java/vn/kma/agent/PcscTransport.java`
- `kma-card-agent/src/main/java/vn/kma/agent/PinKeyVault.java`
- `kma-card-agent/src/main/java/vn/kma/agent/PortraitData.java`
- `kma-card-agent/src/main/java/vn/kma/agent/PrivateStorage.java`
- `kma-card-agent/src/main/java/vn/kma/agent/SimulatorTransport.java`
- `kma-card-agent/src/main/java/vn/kma/agent/VirtualCardInventory.java`
- `kma-card-agent/src/test/java/vn/kma/agent/CardFlowChecks.java`
- `kma-card-agent/src/test/java/vn/kma/agent/CardMatrixChecks.java`
- `kma-card-agent/src/test/java/vn/kma/agent/InventoryChecks.java`
- `kma-card-agent/src/test/java/vn/kma/agent/KeyRecoveryChecks.java`
- `kma-card-agent/src/test/java/vn/kma/agent/OracleInventoryChecks.java`
- `kma-card-agent/src/test/java/vn/kma/agent/PortraitChecks.java`
- `kma-card-agent/test.ps1`
- `oracle-simulator/SimulatorProcess.cs`
- `oracle-simulator/runtime-control.ps1`
