# Ảnh chân dung persistent trên thẻ

Ngày đối chiếu và triển khai: **04/12/2026**. Workspace: `D:\ATBM-SYSTEM\backend`.

## 1. Phạm vi và source thực sự chạy

Không tìm thấy `AGENTS.md` trên đĩa tại root workspace, thư mục cha hoặc các module đã kiểm tra. Hướng dẫn project được cung cấp trong hội thoại vẫn được áp dụng.

| Thành phần | Source/build | Cách chạy |
|---|---|---|
| BE | `compose.yaml`: context `./SmartCard-BE` | Spring Boot trong Docker; override cổng host `18080`. |
| FE | `compose.yaml`: context `./SmartCard-FE` | Vite build trong image web; host `8787`. |
| Agent | `kma-card-agent/src/main/java` | Java 21 trên Windows, port `18787`; không nằm trong Compose. |
| Applet | `SmartCard-FE/card-applet/src/kma/idp/card` | Build CAP, cài vào Oracle/thẻ Java Card; không nằm trong Compose. |

BE hiện xác nhận quyền qua `AgentBackend.view()` → `/api/v1/smart-cards/agent-view`. Ảnh không được gửi tới BE hay lưu vào MySQL trong luồng này. Không cần migration schema BE cho ảnh.

## 2. Hành vi UI

Trong **Thẻ thông minh → đọc/chọn đúng thẻ → Nạp hồ sơ**:

- Thêm trường **Ảnh chân dung**, không bắt buộc.
- Nhận JPEG/PNG tối đa **5 × 1024 × 1024 byte**; kiểm tra magic bytes và giải mã ảnh thực tế bằng `createImageBitmap()`.
- Có xem trước và điều khiển phóng to, vị trí ngang/dọc; vùng cắt luôn **3:4**.
- Vẽ kết quả lên canvas **150 × 200 px**, nền trắng cho vùng alpha, xuất JPEG.
- Thử chất lượng từ **0,90 xuống 0,35**, bước 0,05; chọn JPEG đầu tiên không quá **8.192 byte**. Không giảm kích thước pixel để lách giới hạn.
- Nếu không đạt ở mức 0,35, hiển thị lỗi và yêu cầu ảnh khác.
- Hiển thị số byte đã xử lý; có thể thay hoặc bỏ chọn ảnh mới.
- Bỏ chọn ảnh mới **không xóa ảnh cũ trên thẻ**. Cập nhật metadata không gửi `photoBase64` sẽ giữ ảnh hiện hành.
- Disable nút nạp khi đang xử lý ảnh hoặc đang gửi; ngăn submit trùng bằng khóa thao tác hiện có của UI.
- Trong lúc truyền hiển thị tiến trình từ số khối APDU đã nhận phản hồi; 100% chỉ sau commit và so sánh byte đọc lại.
- Dialog cuộn theo chiều dọc, tối đa 90% chiều cao viewport.

Ảnh gốc không gửi tới agent. Agent vẫn tự giải mã JPEG đã xử lý bằng Java ImageIO, kiểm tra đúng JPEG, kích thước 150 × 200 và giới hạn byte; không tin MIME, tên file hoặc dữ liệu kiểm tra của FE.

## 3. Luồng xuyên suốt

```mermaid
sequenceDiagram
    participant W as Web
    participant A as Agent
    participant B as Backend
    participant C as Thẻ hoặc MOCK
    W->>W: Chọn, giải mã, cắt 3:4 và nén JPEG
    W->>A: POST /card/provision, hồ sơ, PUK và ảnh tùy chọn
    A->>B: Xác nhận phiên, quyền và thẻ được chọn
    B-->>A: Quyền đọc, ghi và chủ sở hữu
    A->>A: Giải mã JPEG, kiểm tra kích thước và dung lượng
    A->>C: SELECT và hỏi khả năng portrait
    opt Không có ảnh mới nhưng thẻ đã có ảnh
        A->>C: Đọc ảnh hiện tại để giữ lại
    end
    A->>C: VERIFY PUK
    A->>C: BEGIN, tổng độ dài và SHA-256
    loop Từng khối tối đa 220 byte
        A->>C: WRITE, offset và dữ liệu
        C-->>A: Status word
        A-->>W: Tiến trình NDJSON
    end
    A->>C: COMMIT
    C->>C: Kiểm tra đầy đủ, hash, cấu trúc và JPEG
    C->>C: AES-CBC vùng dự phòng, đổi vùng active nguyên tử
    A->>C: READ từng khối
    A->>A: So sánh byte với gói đã gửi
    A-->>W: Hồ sơ và ảnh JPEG đọc lại
```

### Gói dữ liệu

```text
u16 profileLength | profile UTF-8 | u16 photoLength | JPEG bytes
```

Hồ sơ UTF-8 vẫn dùng `userCode|fullName|orgUnit|issuedAt`, tối đa 240 byte. Số nguyên là unsigned big-endian. `photoLength=0` biểu diễn hồ sơ mới không có ảnh. Gói hợp lệ tối đa **8.436 byte**.

Metadata và ảnh được commit **cùng một gói**. Không có trường hợp nhận một phần ảnh rồi công nhận metadata mới trong khi ảnh cũ thuộc một hồ sơ khác.

### Giao thức APDU ngắn

CLA `80`, P1/P2 `00`; lệnh SELECT giữ nguyên. Dữ liệu request và response không cần extended APDU.

| INS | Request | Response/thao tác |
|---|---|---|
| `60` | Không | 5 byte: protocol version `1`, active bundle length u16, max JPEG length u16 (`8192` hoặc `0` nếu thiếu bộ nhớ). |
| `62` | Tổng độ dài u16 + SHA-256 32 byte | BEGIN vào vùng dự phòng; chỉ được gọi sau VERIFY PUK (`44`), tiêu thụ trạng thái xác minh PUK. |
| `64` | Offset u16 + 1–220 byte | WRITE; chặn offset âm/tràn/vượt vùng/gửi nhảy khối. Gửi lại đúng đoạn đã nhận được chấp nhận nếu bytes khớp. |
| `66` | Không | COMMIT; chỉ thành công khi đủ byte, đúng SHA-256, đúng giới hạn metadata/ảnh và cấu trúc JPEG. |
| `68` | Offset u16 + độ dài u16 | READ 1–220 byte từ gói active đã giải mã. Không bao giờ trả staging/inactive bank. |

Lệnh cũ `52`/`54` vẫn phục vụ hồ sơ cũ chưa có ảnh. Khi đã có gói portrait, client mới dùng giao thức gói để giữ ảnh; lệnh ghi legacy `52` bị từ chối để tránh làm lệch metadata và ảnh. Lệnh đọc `54` vẫn đọc được metadata của gói mới.

Agent hỏi khả năng bằng `60` trước khi ghi:

- Applet cũ trả `INS_NOT_SUPPORTED`: hồ sơ không ảnh vẫn hoạt động bằng lệnh legacy; yêu cầu có ảnh trả `APPLET_UPDATE_REQUIRED`.
- Applet nhận diện giao thức nhưng max JPEG bằng 0: trả `CARD_MEMORY_INSUFFICIENT` trước BEGIN.

## 4. Thuật toán và bộ nhớ

| Cơ chế | Công dụng | Nơi triển khai |
|---|---|---|
| Canvas JPEG | Resize/cắt/nén ảnh | FE `portrait.js`, `PortraitPicker.jsx`. |
| ImageIO decode | Kiểm tra JPEG thực tế, không chỉ header/MIME | Agent `PortraitData.validate()`. |
| SHA-256 | Kiểm tra gói đủ và đúng nội dung trước commit | `CardClient.writeBundle()`, `MockPortraitStore.command()`, `PortraitStore.commit()`. |
| AES-128-CBC | Mã hóa toàn bộ gói metadata + JPEG trong bộ nhớ thẻ | MOCK `MockPortraitStore`; Java Card `PortraitStore`, dùng `profileKey` hiện có. |
| IV ngẫu nhiên 16 byte | IV riêng mỗi lần commit | MOCK `SecureRandom`; applet `RandomData`. |
| AES-GCM | Snapshot MOCK trên đĩa, phát hiện snapshot bị sửa | `MockPersistence.save()/decrypt()`. Đây là lớp lưu mô phỏng, không thay thuật toán trong applet. |
| RSA/PIN/PUK | Cơ chế ký/xác minh, cho phép ghi và reset hiện có | Không đổi thuật toán đăng nhập; ghi gói vẫn cần PUK, không lấy PUK làm khóa AES. |

SHA-256 truyền trong BEGIN là kiểm tra toàn vẹn truyền tải, không phải MAC độc lập. Applet kiểm tra cấu trúc JPEG/SOF, kích thước và marker; nó không có bộ giải mã JPEG thành pixel. Giải mã ảnh thực tế được thực hiện ở FE và agent trước khi truyền.

### Dự toán bộ nhớ persistent của applet

| Phần | Số byte dữ liệu |
|---|---:|
| Metadata tối đa | 240 |
| Hai trường length | 4 |
| JPEG tối đa | 8.192 |
| Gói rõ tối đa | 8.436 |
| Padding AES tới khối kế tiếp | 12 ở gói tối đa; tối đa 16 với các độ dài khác |
| Một bank ciphertext | 8.448 |
| Hai bank ciphertext | 16.896 |
| Hai IV | 32 |
| Hash BEGIN persistent | 32 |
| Cộng các mảng persistent mới ở trên | 16.960 |

Ngoài ra có object header, references/length/slot, các đối tượng Cipher/MessageDigest/RandomData, vùng hồ sơ legacy, cặp RSA, PIN/PUK và runtime. Không được kết luận thẻ có 8 KiB EEPROM là đủ chỉ vì JPEG có giới hạn 8 KiB.

`PortraitStore` kiểm tra còn ít nhất **18.000 byte persistent** sau khi các phần khác được tạo rồi mới cấp hai bank. Đây là ngưỡng dự phòng theo implementation, **chưa phải chứng nhận bộ nhớ trên chip thật**. Nếu không đủ, applet tiếp tục hỗ trợ luồng legacy và báo khả năng ảnh bằng 0. Máy/SDK phải hỗ trợ thuật toán AES/SHA-256/RSA đã dùng.

Hai bank và các mảng được cấp **một lần khi cài applet**. Thay ảnh nhiều lần không tạo `new byte[]` persistent ở mỗi lần upload. Vùng làm việc 256 byte được tái sử dụng để giải mã đọc từng đoạn; không cần buffer RAM 8 KiB để đọc ảnh.

### Nhất quán khi lỗi

- BEGIN/chunks chỉ ghi vào bank inactive. Ảnh active vẫn đọc được ở giao dịch tiếp theo nếu truyền thất bại.
- Dữ liệu staging chưa commit không được xuất ra qua READ.
- Deselect/reset kết nối xóa bộ đếm upload transient. Thử lại phải SELECT, VERIFY PUK và BEGIN lại; không tự retry PIN/PUK sai.
- COMMIT xác minh hash rồi mã hóa bank inactive. Chỉ dùng Java Card transaction để đổi `length` và `slot`, không đưa cả 8 KiB vào transaction buffer.
- Mất điện giữa ghi/mã hóa inactive không đổi con trỏ active. Đặc tính mất điện này được thiết kế theo persistent/transient memory và transaction của Java Card; **chưa được fault-injection trên thiết bị thật**.
- Nếu commit xong nhưng mất response, dữ liệu mới có thể đã active. Thử lại cùng yêu cầu vẫn tạo một gói hoàn chỉnh, không nối thêm ảnh vào gói cũ.
- Sau commit, agent đọc lại toàn bộ gói và so sánh bytes. Chỉ sau đó mới phát kết quả thành công cho FE.
- Reset `50` xóa ảnh và hồ sơ, tạo lại định danh/khóa theo vòng đời thẻ. Trả thẻ MOCK về kho thay đối tượng thẻ và bỏ snapshot cũ.

## 5. Phân quyền và giới hạn

Không tạo đường HTTP ghi ảnh tách rời để bỏ qua kiểm tra hiện có:

1. `/card/provision` vẫn đi qua `LocalBridgeServer.handleLocked()`.
2. `AgentBackend.view()` xác minh bearer với BE, `VirtualCardInventory.resolve()` hoặc nhánh PCSC/Oracle kiểm tra thẻ được phép truy cập.
3. Ghi/reset cần `card.manage` (`Quản lý cấp phát thẻ`) hoặc quyền quản trị tổng theo BE, đồng thời vẫn cần PUK.
4. Đọc `/card/profile` trả ảnh theo cùng quyền sở hữu thẻ hoặc `card.inventory.read`; không có endpoint ảnh public mới.
5. Request không có quyền bị chặn trước khi bắt đầu truyền APDU.

Giới hạn được kiểm tra tại FE, agent và applet. Agent giới hạn HTTP body hiện có 16 KiB; JPEG Base64 tối đa 10.924 ký tự, metadata thực tế tối đa 240 byte. Payload sai định dạng bị từ chối trước khi ghi. Không nhận ảnh tùy ý 5 MB trực tiếp tại agent: agent chỉ nhận JPEG cuối cùng tối đa 8.192 byte.

## 6. Persistent MOCK và restart

Main mới lưu snapshot tại `.local/mock-cards` **cạnh `agent.properties`**, không phụ thuộc thư mục gọi PowerShell. Có thể ghi đè bằng `KMA_MOCK_STORE` khi test.

- Lưu Card ID, public/private RSA, PIN, bộ đếm thử sai, hồ sơ AES và bank ảnh active.
- Không lưu staging upload dở.
- Snapshot mã hóa AES-GCM; khóa lưu trong `store.key`, thư mục được giới hạn ACL/POSIX theo chủ sở hữu.
- Ghi file tạm rồi thay file snapshot; dùng atomic move khi filesystem hỗ trợ. Nếu không hỗ trợ, fallback replace file không có cùng bảo đảm mất điện như atomic move.
- Dữ liệu snapshot hỏng/khóa không đúng làm agent dừng báo lỗi, không âm thầm tạo thẻ mới để mất quan hệ gán.
- `.local` đã được gitignore. Không commit snapshot, khóa hoặc ảnh người dùng.

MOCK là mô phỏng phần mềm, không có ranh giới bảo vệ khóa tương đương chip. Chủ tài khoản hệ điều hành có quyền đọc khóa mô phỏng; AES-GCM/ACL chỉ bảo vệ cách lưu file cục bộ. JAR cũ chỉ giữ thẻ trong RAM không có snapshot để migrate; thẻ RAM đó mất khi tiến trình cũ dừng như hành vi trước đây.

## 7. File thay đổi và điểm đọc code

| File | Thay đổi/hàm chính |
|---|---|
| [PortraitPicker.jsx](../SmartCard-FE/src/web/PortraitPicker.jsx) | Mới: chọn file, decode thật, crop/zoom, preview, bỏ chọn, chống kết quả xử lý cũ ghi đè kết quả mới. |
| [portrait.js](../SmartCard-FE/src/web/portrait.js) | Mới: `inputFormat`, `cropRect`, `compressPortrait`; constants kích thước byte. |
| [main.jsx](../SmartCard-FE/src/web/main.jsx) | `Field`, `Dialog`, `provisionCardProfile`; ảnh trong hồ sơ đọc lại và progress. |
| [localCardAgent.js](../SmartCard-FE/src/web/localCardAgent.js) | `request`, `agent.provision`: parse NDJSON theo dòng, progress, lỗi và timeout; giữ bearer/selected-card headers. |
| [styles.css](../SmartCard-FE/src/web/styles.css) | Picker/crop/preview/progress, giới hạn chiều cao dialog và cuộn. |
| [errors.json](../SmartCard-FE/src/web/errors.json) | Thông báo lỗi ảnh, memory, interruption, applet và storage. |
| [portrait.test.js](../SmartCard-FE/tests/portrait.test.js) | Mới: hình học crop, magic/size, JPEG quality floor. |
| [localCardAgent.test.js](../SmartCard-FE/tests/localCardAgent.test.js) | NDJSON chia nhỏ dòng, lỗi card và stream không có commit result. |
| [PortraitData.java](../kma-card-agent/src/main/java/vn/kma/agent/PortraitData.java) | Mới: ImageIO decode, dimensions, bundle, Base64 bounds. |
| [MockPortraitStore.java](../kma-card-agent/src/main/java/vn/kma/agent/MockPortraitStore.java) | Mới: staging, double bank, hash, AES-CBC, READ, snapshot active. |
| [MockPersistence.java](../kma-card-agent/src/main/java/vn/kma/agent/MockPersistence.java) | Mới: snapshot AES-GCM, ACL, format nhị phân có bounds, atomic replace. |
| [CardClient.java](../kma-card-agent/src/main/java/vn/kma/agent/CardClient.java) | `UserProfile.photoBase64`, overload `provisionProfile`, `portraitInfo`, `readBundle`, `writeBundle`, đọc legacy. |
| [LocalBridgeServer.java](../kma-card-agent/src/main/java/vn/kma/agent/LocalBridgeServer.java) | `handleProvision`, `handleReadProfile`, `writeEvent`, `profileBody`; giữ authorization gate, dọn executor khi stop. |
| [InMemorySimulatorTransport.java](../kma-card-agent/src/main/java/vn/kma/agent/InMemorySimulatorTransport.java) | APDU mới, reset ảnh, `readState`, `writeState`, persist trạng thái khi thay đổi. |
| [CardOperationException.java](../kma-card-agent/src/main/java/vn/kma/agent/CardOperationException.java) | Map status word thiếu bộ nhớ/trạng thái truyền. |
| [Main.java](../kma-card-agent/src/main/java/vn/kma/agent/Main.java) | Khôi phục kho MOCK persistent, đường dẫn ổn định theo config. |
| [VirtualCardInventory.java](../kma-card-agent/src/main/java/vn/kma/agent/VirtualCardInventory.java) | Khôi phục các thẻ đã lưu; bỏ snapshot cũ khi trả và thay thẻ. |
| [PortraitChecks.java](../kma-card-agent/src/test/java/vn/kma/agent/PortraitChecks.java) | Mới: byte/hash roundtrip, protocol/faults, HTTP phân quyền và persistence/restart. |
| [test.ps1](../kma-card-agent/test.ps1) | Chạy kiểm thử portrait và hai JVM write/read bằng kho test riêng. |
| [PortraitStore.java](../SmartCard-FE/card-applet/src/kma/idp/card/PortraitStore.java) | Mới: persistent banks, memory budget, BEGIN/WRITE/COMMIT/READ và structural JPEG validation. |
| [IdentityApplet.java](../SmartCard-FE/card-applet/src/kma/idp/card/IdentityApplet.java) | Dispatch `60/62/64/66/68`, legacy metadata, reset `50` bao gồm ảnh và khóa. |
| [build.ps1 của applet](../SmartCard-FE/card-applet/build.ps1) | Build thêm PortraitStore, package version 1.1. |
| [InstallApplet.java](../SmartCard-FE/card-applet/tools/InstallApplet.java) | Probe capability; không âm thầm coi applet cũ hỗ trợ ảnh; `--replace` rõ ràng. |
| [install-simulator.ps1](../SmartCard-FE/card-applet/install-simulator.ps1) | `-Replace` tùy chọn để thay applet cũ; mặc định giữ danh tính và từ chối bản không tương thích. |
| [SMART_CARD_FLOWS.md](SMART_CARD_FLOWS.md) | Cập nhật tham chiếu ảnh, reset applet và persistent MOCK. |

Không đổi `SimulatorTransport`/`PcscTransport`: chúng truyền APDU chuẩn, nên giao thức mới đi qua cùng provider. Không đổi source BE hoặc Compose cho ảnh; quyền truy cập đã đi qua BE hiện có. Các file đã có thay đổi từ trước như `IntegrationChecks.java`, `run.ps1`, `CARD_FLOW_REVIEW.md` được giữ lại.

## 8. Kết quả kiểm chứng

| Kiểm tra | Kết quả | Phạm vi |
|---|---|---|
| FE Vite build | PASS | Source FE, không phải tự deploy vào container đang mở. |
| FE tests | 27/27 PASS | Crop geometry, input limits, nén, API/auth, NDJSON, lỗi và các hồi quy hiện có. |
| PortraitChecks | 81 kiểm tra PASS | MOCK và HTTP agent với BE fixture; byte/SHA-256, 40 lần thay ảnh, 8192/8193 byte, JPEG giả, sai pixel, PUK sai, quyền sai, partial commit, offset, thiếu memory, legacy applet, duplicate/corrupt chunks. |
| Hai JVM riêng write/read | PASS | Giữ Card ID và JPEG SHA-256 qua restart tiến trình, dùng kho test riêng. |
| CardFlowChecks | PASS | Vòng đời agent hiện có trên MOCK. |
| InventoryChecks | PASS | 500 ma trận truy cập cộng vòng đời kho thẻ. |
| CardMatrixChecks | 1.096 ca, 0 lỗi; seed 20261204 | APDU/RSA và hồi quy agent trên MOCK. |
| BE compile + IntegrationChecks | 383 kiểm tra PASS | H2/MockMvc, dependency Maven đã resolve; gọi harness trực tiếp. Không phải tuyên bố full Maven verify hoặc MySQL production. |
| Applet javac + converter + installer compile | PASS, CAP tạo được | Converter 26.0; package 1.1 có cảnh báo thiếu export file của minor version trước. Chưa xác nhận tương thích binary với package phụ thuộc; cài thay mới rõ ràng. |
| UI trong trình duyệt | PASS chọn PNG, preview, zoom/crop, dung lượng JPEG và bỏ chọn | Mount component thật trong trang kiểm thử local. Ảnh mẫu sau crop 3.361 byte, sau zoom 3.134 byte. Không dùng ảnh cá nhân. |
| Oracle runtime | CHƯA KIỂM CHỨNG | Không thấy `jcsl.exe` trong runtime tại máy. Có SDK tools/socket provider nhưng thiếu tiến trình simulator. |
| Thẻ/đầu đọc thật | CHƯA KIỂM CHỨNG | Chưa có phiên kiểm thử trên phần cứng, chưa đo EEPROM/RAM/transaction buffer thực tế hoặc ngắt nguồn thật. |

Kiểm thử thiếu bộ nhớ dùng capability fault injection. Kiểm thử mất kết nối/corrupt/retry dùng transport wrapper; không khẳng định đó là ngắt nguồn vật lý. HTTP tests thực thi code agent thật với backend fixture cho admin/owner/other; không thay đổi quyền tài khoản thật.

## 9. Build và cập nhật để sử dụng

### FE/BE đang chạy Docker

```powershell
cd D:\ATBM-SYSTEM\backend
docker compose up -d --build web
```

BE không cần build lại chỉ vì tính năng ảnh, nhưng BE đang chạy phải có API phân quyền thẻ `/api/v1/smart-cards/agent-view` của project hiện tại. Nếu image BE còn ở bản cũ thì cập nhật cả `backend` theo quy trình dự án. Sau đó Ctrl+F5 trên web.

### Agent Windows

Dừng agent cũ bằng Ctrl+C trước khi build JAR chính. Tiến trình Java đang dùng JAR có thể giữ khóa file trên Windows.

```powershell
cd D:\ATBM-SYSTEM\backend\kma-card-agent
$env:JAVA_HOME='C:\Program Files\Java\jdk-21.0.11'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\build.ps1
.\run.ps1
```

Trong lượt triển khai, agent đang mở giữ JAR chính nên bản kiểm tra được đóng gói riêng tại `target/kma-card-agent-portrait.jar`; source đã được biên dịch và kiểm thử. Không tắt tiến trình của người dùng hoặc ghi đè danh tính thẻ RAM đang dùng.

### Build/cài applet khi có Oracle

```powershell
cd D:\ATBM-SYSTEM\backend\SmartCard-FE\card-applet
$env:JAVA_HOME='C:\Program Files\Java\jdk-21.0.11'
.\build.ps1
.\install-simulator.ps1
```

CAP: `build/cap/kma/idp/card/javacard/card.cap`. Cần Oracle đang chạy cổng 9025, cấu hình secure channel phù hợp và đủ bộ nhớ. Script mặc định không tự xóa applet cũ.

Nếu applet hiện tại chưa hỗ trợ ảnh, cần **chủ động thay applet**:

```powershell
.\install-simulator.ps1 -Replace
```

**`-Replace` xóa applet/package cũ và danh tính, khóa, PIN/hồ sơ/ảnh trong instance cũ.** Sau đó đọc Card ID/fingerprint mới và cấp lại trên BE; không tiếp tục dùng credential cũ. Nếu có applet khác phụ thuộc package hoặc applet AID khác, kiểm tra cấu hình triển khai trước, không dùng lệnh này mù quáng.

Thẻ thật cần công cụ GlobalPlatform/secure channel của nhà phát hành và quyền cài CAP phù hợp. Script trên chuyên cho Oracle cấu hình cục bộ, không phải công cụ tự động cập nhật mọi đầu đọc/thẻ thật.

### Chạy lại kiểm thử

```powershell
cd D:\ATBM-SYSTEM\backend\SmartCard-FE
npm test
npm run build

cd ..\kma-card-agent
.\test.ps1
```

Không chạy test với kho snapshot đang dùng để demo. `test.ps1` đã đặt kho riêng dưới output test cho kiểm tra persistence.
