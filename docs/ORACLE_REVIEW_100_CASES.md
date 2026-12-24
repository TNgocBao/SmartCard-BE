# Rà soát SmartCard: 100 testcase tập trung

Ngày kiểm chứng: 24/12/2026. Phạm vi: kho Oracle một cổng 9025, quản trị PIN/PUK, gán/cấp lại thẻ, Agent HTTP và thông báo lỗi trên FE.

## Kết quả và phạm vi thực tế

| Nhóm | Kết quả | Cách kiểm chứng |
|---|---|---|
| Kho thẻ Oracle | 30/30 | Chạy chính `OracleCardInventory`, thay runtime native bằng thẻ phần mềm và snapshot độc lập |
| HTTP Agent, quyền và lỗi BE | 40/40 | Chạy HTTP server Agent thật; backend kiểm tra quyền là HTTP fixture nội bộ |
| FE: lỗi, timeout, mất kết nối và stream ảnh | 30/30 | Chạy client Agent thật với HTTP response giả lập, qua `formatError` dùng cho toast |
| Tổng bộ tập trung | **100/100 đạt** | Không tính trùng các lần chạy lại |

Kiểm tra bổ sung trong lượt này:

- Toàn bộ kiểm thử FE: **58/58**, bao gồm 30 ca trong bảng trên.
- BE: **56** bước kiểm tra exception bằng MockMvc/servlet độc lập đạt. Không kết nối database thật, SMTP hoặc mạng bên ngoài.
- `KeyRecoveryChecks`, `CardFlowChecks`, `OracleInventoryChecks`: đạt.
- `PortraitChecks`: **85** bước đạt; ghi và đọc bằng hai JVM riêng cho kết quả Card ID và SHA-256 JPEG giống nhau.
- Build Agent Java 21 và FE/Vite: đạt. Applet và BE không đổi thuật toán trong lượt rà soát này; kết quả build trước xem `PIN_PUK_ORACLE_LIFECYCLE.md`.
- Chrome: dùng component `Notification` và formatter thật trong trang kiểm tra tách biệt. Đã quan sát toast sai PIN hiển thị trên hộp thoại modal, đúng số lượt thử, đóng được; cảnh báo mất phản hồi reset hiển thị đúng nội dung. Đây không phải thao tác reset lên dữ liệu người dùng.
- Soát tĩnh: 72 mã lỗi literal của Agent có thông báo tiếng Việt tương ứng; PIN/PUK sai có thêm số lần thử còn lại. Không coi kiểm tra từ điển là đã kích hoạt mọi exception trên thiết bị thật.

**Chưa kiểm chứng trên Oracle VM hoặc thẻ vật lý.** `jcsw.exe` trong môi trường này còn lỗi Windows `Illegal System DLL Relocation`. Runtime thay thế không chứng minh applet chạy được PBKDF2/GCM trên Oracle, hiệu năng KDF, dung lượng chip, hoặc cơ chế native dừng/lưu simulator. Không có snapshot người dùng nào bị xóa hoặc thay applet trong lượt kiểm tra.

## Các lỗi và tình huống đã xử lý

1. HttpServer nhận đường dẫn theo tiền tố: `/card/recover-pin/extra` có thể đi vào handler mà không được nhận diện là thao tác quản trị. Agent nay yêu cầu đường dẫn khớp chính xác; kiểm tra method trước khi đồng bộ kho.
2. JSON Unicode sai từng có thể thành lỗi 500; trường trùng, object lồng, dấu phẩy cuối và scalar không hợp lệ được trả `INVALID_JSON`/400.
3. Mất metadata lỗi trong stream nạp ảnh: giữ `errorCode`, HTTP status, APDU status và số lượt PIN/PUK để formatter báo đúng lỗi.
4. Stream thiếu kết quả commit, progress sai hoặc dữ liệu xuất hiện sau kết quả bị từ chối, tránh báo thành công khi truyền chưa hoàn tất.
5. Backend hết phiên, thiếu quyền, quá giới hạn, timeout và phản hồi sai giao thức được phân biệt thay cho lỗi kết nối thẻ chung.
6. Mất kết nối khi đổi PIN/PUK, phục hồi PIN hoặc reset được báo là kết quả chưa xác định. Client không tự gửi lại lệnh có thể đã thành công.
7. Kho thẻ phát hiện file trạng thái mất, trùng Card ID hoặc index hỏng; không tự thay bằng thẻ trắng. Lỗi lưu/đọc sau reset làm kho ngừng chuyển tiếp thay vì công bố trạng thái chưa chắc chắn.
8. Giải phóng file lock khi mở kho thất bại; đóng kho idempotent, từ chối truy cập sau đóng. Nhật ký reset ghi qua file tạm rồi thay thế; ID mới chỉ công bố sau khi lưu snapshot.
9. Toast đặt trong lớp hiển thị của dialog khi dialog mở, dùng chung một component và chỉ một thông báo; không còn nằm sau backdrop.
10. Không cho chọn người nhận đang có thẻ khác trước khi xóa/cấp lại thẻ; vẫn cho chủ cũ nhận lại chính thẻ đang xử lý.
11. Thêm bước `reset-check`: xác thực quyền quản trị, định dạng PIN/PUK và PUK hiện tại trước khi UI thu hồi liên kết BE. Nhập sai PUK không làm UI thu hồi liên kết cũ. Bước này không xóa hồ sơ, không đổi Card ID/RSA; đóng phiên sau xác thực. Reset thật tiếp tục xác thực PUK và kiểm tra thẻ đã được thu hồi.

## Kết luận nghiệp vụ

- Một tài khoản có tối đa một thẻ đang hoạt động. Nạp hồ sơ không đổi chủ của thẻ đã gán.
- Quên PIN: quản trị viên có quyền và biết PUK dùng **Đặt lại PIN**, giữ nguyên dữ liệu và danh tính.
- **Xóa và cấp lại** là thao tác riêng: kiểm tra đầu vào/PUK trước, thu hồi liên kết cũ, reset thẻ, nạp hồ sơ và đăng ký danh tính mới.
- BE và thẻ là hai nơi lưu trạng thái riêng; không có transaction bao trùm cả hai. Nếu mất kết nối sau khi thu hồi, thẻ có thể đang ở trạng thái RETURNED hoặc đã reset; không tự khôi phục liên kết hoặc lặp lại reset. Làm mới kho, đối chiếu danh tính và tiếp tục từ trạng thái thực tế. Nhật ký reset dùng để đối chiếu lại ID khi mất phản hồi.
- Kho Oracle lưu mỗi thẻ một file; chỉ một simulator chạy trên 9025. Phải lưu và dừng thẻ A xong mới nạp B. Lỗi lưu làm việc chuyển thẻ dừng lại.
- Không còn lựa chọn nghiệp vụ cần người dùng chốt thêm trong phạm vi đã thống nhất. Còn việc sửa môi trường DLL và smoke test Oracle thật trước khi kết luận đủ điều kiện demo bằng Oracle.

## File sửa hoặc bổ sung trong lượt rà soát

Đường dẫn tính từ `D:\ATBM-SYSTEM\backend`:

- `kma-card-agent/src/main/java/vn/kma/agent/AgentBackend.java`
- `kma-card-agent/src/main/java/vn/kma/agent/CardClient.java`
- `kma-card-agent/src/main/java/vn/kma/agent/CardInventory.java`
- `kma-card-agent/src/main/java/vn/kma/agent/CardOperationException.java`
- `kma-card-agent/src/main/java/vn/kma/agent/JsonUtil.java`
- `kma-card-agent/src/main/java/vn/kma/agent/LocalBridgeServer.java`
- `kma-card-agent/src/main/java/vn/kma/agent/OracleCardInventory.java`
- `kma-card-agent/src/main/java/vn/kma/agent/OracleSimulatorRuntime.java`
- `kma-card-agent/src/test/java/vn/kma/agent/OracleInventoryChecks.java`
- `kma-card-agent/src/test/java/vn/kma/agent/OracleReviewChecks.java`
- `kma-card-agent/review.ps1`
- `SmartCard-FE/src/web/Notification.jsx`
- `SmartCard-FE/src/web/localCardAgent.js`
- `SmartCard-FE/src/web/main.jsx`
- `SmartCard-FE/src/web/errors.json`
- `SmartCard-FE/tests/localCardAgent.test.js`
- `SmartCard-FE/tests/oracleReview.test.js`
- `docs/ORACLE_REVIEW_100_CASES.md`
- `docs/PIN_PUK_ORACLE_LIFECYCLE.md`

## Chạy lại và áp dụng bản sửa

Tại `D:\ATBM-SYSTEM\backend`, cần JDK 21+ và Node có hỗ trợ Node test runner/import JSON:

```powershell
.\kma-card-agent\review.ps1
.\kma-card-agent\build.ps1
cd .\SmartCard-FE
npm test
npm run build
```

`review.ps1` không gọi Oracle native và không cần MySQL. Hai bằng chứng máy đọc được nằm tại `kma-card-agent/target/oracle-review.json` và `kma-card-agent/target/oracle-fe-review.xml`.

Để áp dụng lên hệ thống chạy Docker, tại thư mục backend:

```powershell
docker compose up -d --build backend web
```

Dừng Agent cũ bình thường rồi chạy `kma-card-agent/run.ps1` để dùng JAR vừa build. Không chạy song song simulator thủ công và kho Oracle do Agent quản lý. Lượt rà soát này không triển khai Docker hoặc thay applet đang chứa dữ liệu. Hướng dẫn nâng applet v2 và lưu trạng thái nằm trong `PIN_PUK_ORACLE_LIFECYCLE.md`.

## Danh sách testcase

Tên dưới đây giữ đúng tên kỹ thuật trong kết quả thực thi để tiện đối chiếu source.

| ID | Kiểm tra | Kết quả |
|---|---|---|
| O01 | Create one free slot initially | PASS |
| O02 | Repeated refresh does not create extra cards | PASS |
| O03 | Read-only inventory permission cannot create cards | PASS |
| O04 | Ordinary user cannot initialize the warehouse | PASS |
| O05 | Assigning the last free card adds one reserve | PASS |
| O06 | Assigning the second reserve creates the third slot | PASS |
| O07 | Returning a card never silently erases or rotates it | PASS |
| O08 | A/B/A snapshots retain independent profiles | PASS |
| O09 | Owner lists only the assigned card | PASS |
| O10 | Another user sees no card | PASS |
| O11 | Owner cannot resolve another slot | PASS |
| O12 | Inventory reader cannot recover or write | PASS |
| O13 | Unknown ID never selects a different card | PASS |
| O14 | Unknown login selector fails without loading | PASS |
| O15 | Server selector loads the matching identity | PASS |
| O16 | Inventory exposes a state filename and no secret fields | PASS |
| O17 | Shutdown saves the active image once | PASS |
| O18 | A closed warehouse rejects subsequent requests | PASS |
| O19 | Save completes before loading the next slot | PASS |
| O20 | Load failure blocks further automatic switching | PASS |
| O21 | Save failure does not load the next card | PASS |
| O22 | Failed new-card snapshot is not published | PASS |
| O23 | Failed reset checkpoint cannot publish the new ID | PASS |
| O24 | Reset journal reconciles an interrupted response after restart | PASS |
| O25 | Image identity mismatch is rejected | PASS |
| O26 | Missing image cannot be replaced with a blank card | PASS |
| O27 | Invalid index releases its lock for repair | PASS |
| O28 | Duplicate IDs in the index are rejected | PASS |
| O29 | Index-write failure blocks the warehouse | PASS |
| O30 | Reset cannot replace another slot with a duplicate identity | PASS |
| H01 | Health is readable without a session | PASS |
| H02 | Missing bearer is rejected | PASS |
| H03 | Blank bearer is rejected | PASS |
| H04 | Wrong origin is rejected | PASS |
| H05 | Missing bridge header is rejected | PASS |
| H06 | Wrong HTTP method fails before warehouse synchronization | PASS |
| H07 | Recovery path suffix cannot bypass admin authorization | PASS |
| H08 | Reset path suffix is not a reset endpoint | PASS |
| H09 | Provision path suffix is rejected | PASS |
| H10 | Allowed preflight returns exact CORS origin | PASS |
| H11 | Untrusted preflight is rejected | PASS |
| H12 | Malformed JSON is HTTP 400 | PASS |
| H13 | Invalid Unicode escape is not HTTP 500 | PASS |
| H14 | Trailing JSON comma is rejected | PASS |
| H15 | Duplicate secret fields are rejected | PASS |
| H16 | Nested PIN objects are rejected | PASS |
| H17 | Invalid scalar JSON tokens are rejected | PASS |
| H18 | Oversized HTTP request is HTTP 413 | PASS |
| H19 | Missing PIN identifies the field error | PASS |
| H20 | Non-numeric PIN is rejected before VERIFY | PASS |
| H21 | Wrong PIN preserves remaining tries | PASS |
| H22 | Owner can read with the correct PIN | PASS |
| H23 | Another user cannot read this card | PASS |
| H24 | Owner with PUK still cannot provision without admin permission | PASS |
| H25 | Inventory reader cannot recover PIN | PASS |
| H26 | Assigned card cannot change its profile owner | PASS |
| H27 | Reset preflight validates PUK without retiring or erasing the assigned card | PASS |
| H28 | Streamed PUK failure retains code, status and tries | PASS |
| H29 | Successful streamed provisioning returns progress and committed result | PASS |
| H30 | Invalid JPEG is rejected before sending bytes | PASS |
| H31 | Backend 401 remains an authentication failure | PASS |
| H32 | Backend 403 remains access denied | PASS |
| H33 | Backend throttling is not reported as a card connection error | PASS |
| H34 | Backend outage reports unavailable | PASS |
| H35 | Malformed backend response is HTTP 502 | PASS |
| H36 | Incomplete authorization view fails closed | PASS |
| H37 | Malformed login selector is a protocol error, not a null-pointer error | PASS |
| H38 | Card data-invalid status has its own exception | PASS |
| H39 | PUK recovery unblocks PIN without changing identity or profile | PASS |
| H40 | Secrets are absent from JSON error responses | PASS |
| N01 | HTTP PIN_INVALID reaches the Vietnamese toast formatter | PASS |
| N02 | HTTP PUK_INVALID reaches the Vietnamese toast formatter | PASS |
| N03 | HTTP PIN_BLOCKED reaches the Vietnamese toast formatter | PASS |
| N04 | HTTP PUK_BLOCKED reaches the Vietnamese toast formatter | PASS |
| N05 | HTTP CARD_ACCESS_DENIED reaches the Vietnamese toast formatter | PASS |
| N06 | HTTP ORACLE_STATE_MISSING reaches the Vietnamese toast formatter | PASS |
| N07 | HTTP CARD_MEMORY_INSUFFICIENT reaches the Vietnamese toast formatter | PASS |
| N08 | HTTP CARD_AUTHORIZATION_TIMEOUT reaches the Vietnamese toast formatter | PASS |
| N09 | HTTP CARD_BACKEND_RESPONSE_INVALID reaches the Vietnamese toast formatter | PASS |
| N10 | HTTP CARD_DATA_INVALID reaches the Vietnamese toast formatter | PASS |
| N11 | offline agent is reported as unavailable | PASS |
| N12 | read timeout is distinguishable from an offline agent | PASS |
| N13 | lost reset response requires checking the card before retry | PASS |
| N14 | lost PIN recovery response is uncertain | PASS |
| N15 | lost PUK change response is uncertain | PASS |
| N16 | lost PIN change response is uncertain | PASS |
| N17 | response-body network failure preserves write uncertainty | PASS |
| N18 | malformed successful JSON never becomes a success notification | PASS |
| N19 | streamed PUK error retains its retry count and APDU status | PASS |
| N20 | incomplete portrait transfer never reports success | PASS |
| N21 | reject negative progress | PASS |
| N22 | reject progress above 100 | PASS |
| N23 | reject non-integer progress | PASS |
| N24 | reject regressing progress | PASS |
| N25 | reject unknown event type | PASS |
| N26 | reject missing committed result | PASS |
| N27 | reject malformed committed result | PASS |
| N28 | reject null event | PASS |
| N29 | reject events after commit | PASS |
| N30 | complete progress and committed result reach the caller once | PASS |
