# SSO: hộp thoại HTTP và trang dịch vụ riêng — 27/12/2026

## Tái hiện trên dịch vụ đang chạy

- `GET http://localhost:3001/api/me` trả 200, `authenticated=false`: chưa đăng nhập là trạng thái bình thường.
- `GET /login` tại RP chuyển hướng 302 tới IdP `/oauth2/authorize`, đúng luồng SSO.
- IdP trả 401, JSON `{"error":"invalid_client"}`, kèm **`WWW-Authenticate: Basic realm="SmartCard OIDC"`**. Đây là header kích hoạt hộp thoại HTTP Basic của trình duyệt, không phải form đăng nhập SmartCard.
- Theo `SsoRepository.client`, client chỉ được chấp nhận khi `client_id=sso-demo`, `protocol=OIDC`, `status=ACTIVE`. Phản hồi hiện tại chứng tỏ chưa có đúng một client đáp ứng các điều kiện này; chưa kết luận riêng là thiếu bản ghi hay sai trạng thái/protocol.
- Không điều khiển được Cốc Cốc: công cụ Windows dừng vì chưa hỗ trợ chính sách URL cho trình duyệt này; plugin Browser được chọn nhưng không có công cụ điều khiển khả dụng trong phiên. Kết quả ở trên là HTTP trực tiếp, không phải quan sát UI Cốc Cốc.

## Bản sửa

- BE `SsoExceptionHandler`: authorize/logout không phát Basic/Bearer challenge. Token/introspection/revocation vẫn giữ xác thực client; UserInfo vẫn giữ Bearer challenge.
- Trình duyệt nhận trang lỗi tiếng Việt nếu yêu cầu authorize không hợp lệ; caller JSON vẫn nhận lỗi giao thức. Không chuyển hướng tới URI của client chưa được xác minh; không đưa tham số/token/secret vào HTML.
- RP: đăng nhập thành công chuyển 302 tới **`/workspace`**, không còn mở khung hồ sơ tại `/`.
- Trang `/` dành cho đăng nhập. Trang `/workspace` là Cổng dịch vụ/kênh giao dịch riêng, có tổng quan, hồ sơ và hai loại đăng xuất. Không có phiên RP thì server chuyển về `/`.
- Script kiểm tra UserInfo trước khi hiện nội dung trang dịch vụ, tiếp tục phát hiện phiên bị thu hồi. Token ở máy chủ, trình duyệt chỉ giữ cookie phiên mờ như trước.

## Kiểm chứng

- Biên dịch BE bằng JDK 21 và dependency cache: đạt.
- `SsoErrorChecks`: **23/23 bước đạt** qua MockMvc cô lập, không mở kết nối mạng. Kiểm tra bỏ popup ở authorize/logout, HTML tiếng Việt, JSON, giữ Basic/Bearer ở endpoint phù hợp, không phản chiếu client/redirect chưa tin cậy.
- `sso-demo npm test`: **42/42 test đạt**, gồm controller trang thực chạy với DOM fixture và HTTP/RSA fixture. Kiểm tra chuyển trang, trang riêng cần phiên, guest không bị lỗi invalid, logout và thu hồi phiên.
- Không ghi nhận đã test visual trên Cốc Cốc hoặc đã đăng nhập end-to-end trên client thật sau bản sửa. Không tự sửa database hay vượt qua MFA để đăng ký client.

## Cập nhật và sử dụng

Bản Docker đang chạy vẫn là bản trước sửa. Docker Engine hoạt động nhưng Docker API tiếp tục từ chối quyền của phiên công cụ; chưa triển khai được thay đổi lên container.

Trong PowerShell có quyền Docker, tại `D:\ATBM-SYSTEM\backend`:

```powershell
docker compose -f compose.yaml -f compose.override.yaml -f compose.sso-demo.yaml up -d --build --no-deps backend sso-demo
```

Sau đó đăng nhập IdP tại `http://localhost:8787`, vào **Ứng dụng SSO** và đăng ký/kiểm tra `sso-demo` theo [README](../sso-demo/README.md). Giữ cùng hostname localhost, redirect `http://localhost:3001/auth/callback`, logout URI `http://localhost:3001/auth/logged-out`, scope `openid profile email offline_access`, loại PUBLIC, trạng thái ACTIVE.

Mở lại `http://localhost:3001/` và bắt đầu đăng nhập mới. Luồng đúng: RP → IdP → xác thực (hoặc dùng phiên SSO) → callback → `/workspace`.
