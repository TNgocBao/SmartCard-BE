# Rà soát SmartCard Backend, Frontend và Agent

## Kết luận cho buổi demo

Dùng cấu hình local với agent `MOCK`, chọn **Giả lập · MOCK hoặc Oracle** trên giao diện. Backend và agent đã giao tiếp qua HTTP trên loopback với H2 tạm. Lượt cuối đã kiểm chứng reset, ghi/đọc hồ sơ AES, đồng bộ khóa mới, từ chối thẻ cũ và đăng nhập bằng thẻ mới. Luồng này phù hợp để trình bày cơ chế nạp/đọc hồ sơ, gán thẻ và đăng nhập. Phần cứng NFC, Oracle Simulator, trình duyệt tương tác và cấu hình phát hành JDK 25/MySQL chưa được xác nhận trong lượt này.

## Luồng hiện có

| Use case | Giao diện và backend | Dữ liệu, khóa hoặc cơ chế | Bằng chứng kiểm thử |
|---|---|---|---|
| Kích hoạt tài khoản | Admin tạo tài khoản, gửi mời. Người dùng nhập token, đặt mật khẩu và thiết lập TOTP | Token mời ngẫu nhiên dùng một lần, DB lưu hash. Mật khẩu dùng BCrypt. TOTP dùng secret riêng | Backend H2 và contract FE–BE |
| Đăng nhập mật khẩu | Nhập username, mật khẩu, thêm TOTP nếu chính sách yêu cầu | BCrypt đối chiếu mật khẩu; sau xác thực mới cấp phiên | Backend H2, contract và HTTP local |
| Đăng nhập OTP email | Yêu cầu OTP rồi nhập mã nhận được | OTP lưu dưới dạng BCrypt, transaction token liên kết yêu cầu với bước kiểm tra | Backend có test nghiệp vụ; cấu hình SMTP có bộ test riêng. Chuyển thư thực tế chưa chạy lại |
| Khôi phục | Nhập mã khôi phục, đi qua thiết lập lại, nhận bộ mã mới | Recovery code ngẫu nhiên, hash gắn tài khoản, tiêu thụ một lần; TOTP có secret mới | Backend H2. Giao diện trình duyệt chưa chạy lại |
| Passkey | Đăng ký Passkey trong mục phương thức và đăng nhập có hoặc không nhập username | Authenticator giữ private key theo cơ chế của thiết bị; backend lưu public key và kiểm tra challenge, origin, RP ID, chữ ký | Backend dùng authenticator ảo; frontend test payload. Thiết bị FIDO thật chưa chạy |
| Đọc định danh thẻ | Kết nối đầu đọc, đọc Card ID và fingerprint, đối chiếu trước khi gán | APDU SELECT, 10, 20, 21. ID 16 byte, public key RSA-2048 SPKI, fingerprint SHA-256 | Mock, HTTP agent và contract |
| Nạp hồ sơ | UI Thẻ thông minh → Nạp hồ sơ. Nhập PUK, mã người dùng, họ tên và đơn vị | UTF-8 4 trường gồm cả thời điểm nạp, tối đa 240 byte. APDU 44 và 52. Khóa AES-128 nội bộ thẻ/mock, IV mới cho mỗi lần ghi | Ma trận mock và HTTP agent. CAP đã build, chưa chạy trên chip |
| Đọc hồ sơ | UI Thẻ thông minh → Đọc hồ sơ, phân biệt thẻ trắng và có dữ liệu | APDU 54. Thẻ giải mã, trả dữ liệu rõ qua APDU và agent | Mock và HTTP agent. Kiểm tra thao tác UI bằng build và rà mã |
| Gán thẻ | Admin chọn tài khoản và đối chiếu lại thẻ trước khi gửi | Backend lưu Card ID, public key, transport và trạng thái. Gán thông thường dựa vào quyền admin và xác nhận fingerprint | Backend, contract và HTTP local |
| Đăng nhập thẻ | Đọc ID → lấy challenge → kiểm PIN → ký → backend kiểm chữ ký → MFA nếu có | Challenge ngẫu nhiên TTL 60 giây. APDU 40/30. SHA256withRSA; private key ở thẻ/mock, public key ở backend. PIN chỉ tới agent. Challenge dùng thành công một lần | H2, contract và HTTP qua agent mock |
| Đổi PIN | Nhập PIN cũ, PIN mới và xác nhận ngay trên UI thẻ | APDU 40/42; PIN gồm 6–12 chữ số. Thẻ giới hạn 5 lần nhập sai | Mock và kiểm tra vòng đời |
| Reset và nạp lại | Admin xác nhận thẻ, đổi định danh và nạp hồ sơ, đồng bộ credential mới. UI giữ tiến độ trong phiên để tiếp tục nếu bước sau lỗi | MOCK dùng PUK và INS 50 để tạo lại ID, RSA/AES, PIN. Backend cấp enrollment challenge, ràng buộc với admin, tài khoản, loại đầu đọc, Card ID và dấu vân tay khóa; thẻ ký proof-of-possession | HTTP local kiểm reset → nạp hồ sơ → ký proof → thu hồi thẻ cũ → đăng nhập thẻ mới. CAP hiện chưa hỗ trợ INS 50 |
| Xem và thu hồi thẻ | Xem thẻ và 50 sự kiện gần nhất của chính mình. Người dùng quản lý phương thức tại mục Phương thức xác thực | Lịch sử và credential nằm trong DB. Backend kiểm chủ sở hữu hoặc quyền admin tùy endpoint | Backend và HTTP local; UI mới có build |
| Phiên đăng nhập | Xem, thu hồi từng phiên, đăng xuất. Admin có thể thu hồi mọi phiên của tài khoản | Access token RS256, TTL 5 phút. Refresh token ngẫu nhiên lưu hash và xoay vòng. Backend từ chối phiên bị thu hồi | Backend H2, FE–BE và frontend tests |
| Quản lý phương thức | Xem chi tiết, đổi tên, thu hồi credential, thay TOTP, tạo lại mã khôi phục | Quyền theo tài khoản và bước xác thực bổ sung tùy thao tác; TOTP mới kích hoạt sau xác minh mã | Backend H2 và code UI. Chưa click toàn bộ thao tác |
| Quản trị | Dashboard, tài khoản, phân vai và quyền, danh mục dữ liệu, vòng đời khóa ký/JWKS | RBAC phía backend, JWT là thông tin xác thực và backend kiểm quyền trên thao tác; khóa ký không gửi private key ra UI | Backend H2, contract và frontend build |
| Chính sách WebAuthn theo vai trò | Backend có GET/PUT policy; chưa thấy màn chỉnh policy riêng. Giao diện tài nguyên quản trị không đồng nghĩa với form cho từng bảng | Backend áp chính sách theo vai trò | Kiểm tra bằng mã nguồn và bộ nghiệp vụ H2 |
| OAuth2/OIDC/SSO | Có JWT, JWKS và phiên nội bộ. Chưa có luồng trình duyệt OAuth2/OIDC đầy đủ cho ứng dụng bên thứ ba | Khóa ký công khai qua JWKS; chưa có đầy đủ authorization/token discovery, consent và SSO | Đã đối chiếu controller và UI |

## Phân biệt các loại khóa

| Mục đích | Thuật toán | Khóa được giữ ở đâu |
|---|---|---|
| Bảo mật hồ sơ lưu trên thẻ | AES-128-CBC, IV mới mỗi lần ghi, padding PKCS#7 | Java Card lưu khóa AES nội bộ; MOCK giữ khóa và ciphertext trong RAM. Hồ sơ trả dạng rõ khi đọc. Hiện chưa có MAC cho ciphertext và đọc hồ sơ chưa yêu cầu PIN |
| Chứng minh thẻ giữ khóa | RSA-2048, SHA256withRSA | Private key dùng để ký challenge trong applet/mock. Backend lưu public key SPKI để xác minh. Đây là chữ ký, không phải luồng mã hóa hồ sơ |
| Bảo vệ secret của backend | AES-256-GCM, nonce 12 byte, tag 128 bit và AAD theo mục đích | Backend dùng master key cấu hình qua APP_ENCRYPTION_KEY_B64 hoặc khóa local. Secret TOTP được bảo vệ ở tầng DB |
| Ký access token | RSA, RS256, định danh khóa kid | Private key của IdP ở backend, tách riêng với khóa RSA từng thẻ. JWKS cung cấp public key; server kiểm issuer, audience, hạn và phiên |
| Xác minh TOTP | HMAC-SHA1 | Khóa bí mật chia sẻ giữa Authenticator và backend. QR cung cấp secret lúc thiết lập |
| Mật khẩu và token | BCrypt hoặc SHA-256 tùy loại | BCrypt cho mật khẩu/OTP email. Token ngẫu nhiên và mã khôi phục lưu dưới dạng hash. PIN/PUK của thẻ xử lý ở applet hoặc agent mock |

## Thay đổi sau rà soát

- Trang thẻ có khu vực hồ sơ và khu vực thẻ/lịch sử riêng. Bố cục tự chuyển một cột trên màn hình hẹp và bảng có cuộn ngang. Giao diện báo phản hồi agent hỏng thay vì coi là đọc hồ sơ thành công.
- Đối chiếu thẻ đang cắm trước khi đổi PIN, nạp hồ sơ và reset. Nếu thẻ đang được gán, UI chỉ cho nạp lại vào tài khoản đang sở hữu thẻ đó. Retry giữ metadata trong bộ nhớ phiên, yêu cầu nhập lại bí mật cần thiết.
- Backend kiểm challenge nạp lại thuộc admin đã khởi tạo và kiểm tra lại trạng thái tài khoản trước khi ghi credential.
- Đã rà giới hạn thực tế. Reset chip chưa được triển khai, PUK mặc định chỉ dành cho lab. MOCK mất dữ liệu khi dừng. So khớp lại Card ID ở UI giảm nhầm thẻ nhưng vẫn là hai yêu cầu agent riêng.

## Kiểm thử và cách chạy lại

- Backend: 381 kiểm tra H2, 9 migration. Lượt trước cùng bộ công cụ có 56 kiểm tra xử lý ngoại lệ và 13 kiểm tra cấu hình SMTP.
- Frontend: 17 test JavaScript, 25 kiểm tra Java API, 14 kiểm tra gateway HTTP. Vite build thành công.
- Card Agent: 1.096 trường hợp trên mỗi seed, hai seed, toàn bộ qua trong lượt kiểm tra thẻ. Xem [CARD_FLOW_REVIEW.md](CARD_FLOW_REVIEW.md) để đọc đầu vào và kết quả từng trường hợp.
- Bộ FE–BE qua 23 kiểm tra, dùng Spring Security thật cùng H2, frontend adapter Java và I/O mô phỏng. HTTP local kiểm agent mock và Tomcat thật. Các test này không thay cho một lần thao tác trực quan trên trình duyệt. Kết nối trình duyệt của phiên không khả dụng để kiểm chứng hình ảnh desktop/mobile.
- Chạy `npm --prefix SmartCard-FE test`, `npm --prefix SmartCard-FE run build` và `.\kma-card-agent\test.ps1` từ gốc repo. Các bài test backend và tích hợp chạy với JDK 21 và dependency cache sẵn có. Bản Maven phát hành theo POM JDK 25, MySQL, SMTP thực tế và phần cứng vẫn cần môi trường tương ứng.
