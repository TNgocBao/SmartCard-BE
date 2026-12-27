# Ứng dụng đăng nhập qua SmartCard

Ứng dụng riêng tại **http://localhost:3001**, dùng SmartCard làm IdP. Không có database người dùng riêng, không nhận mật khẩu/PIN và không gọi Card Agent. Node22+, không cần cài thêm package.

## Chạy cùng Docker Compose

Tại `D:\ATBM-SYSTEM\backend`:

```powershell
docker compose -f compose.yaml -f compose.override.yaml -f compose.sso-demo.yaml up -d --build
```

File bổ sung chỉ dành cho demo HTTP localhost: IdP `http://localhost:8787`, demo `http://localhost:3001`. Dùng thống nhất **localhost**, không đổi sang127.0.0.1 giữa luồng. Đăng nhập lại IdP sau khi đổi issuer để tạo phiên/cookie mới.

File lab cũng đặt WebAuthn RP ID/origin về localhost. Passkey đã đăng ký cho `smartcart.local` không dùng được tại localhost; dữ liệu đăng ký cũ vẫn được giữ. Nếu cần dùng nguyên Passkey/domain hiện có, giữ cấu hình HTTPS của IdP, chạy demo bằng Node với issuer đó và đăng ký redirect của demo; không áp dụng file lab.

1. Vào IdP → đăng nhập quản trị với MFA → **Ứng dụng SSO → Đăng ký ứng dụng**. Thao tác quản trị cần AAL2 trong5 phút gần nhất; nếu báo cần xác thực bổ sung, đăng nhập lại bằng phương thức đáp ứng chính sách.
2. Giữ cấu hình điền sẵn:

   | Trường | Giá trị |
   |---|---|
   | Mã ứng dụng | `sso-demo` |
   | Loại | `PUBLIC` |
   | Redirect URI | `http://localhost:3001/auth/callback` |
   | Địa chỉ sau đăng xuất | `http://localhost:3001/auth/logged-out` |
   | Scope | `openid profile email offline_access` |

3. Mở demo → **Đăng nhập qua SmartCard** → xác thực tại IdP bằng mật khẩu/thẻ/Passkey và MFA theo chính sách. Sau đó trình duyệt chuyển hẳn sang **Kênh giao dịch** tại `http://localhost:3001/workspace`, tách khỏi trang đăng nhập. Trang này có tổng quan, thông tin tài khoản và đăng xuất; các nghiệp vụ dịch vụ có thể bổ sung tại đây.
4. Chọn **Đăng xuất ứng dụng**, rồi đăng nhập qua SmartCard lần nữa. Nếu phiên IdP còn hợp lệ, không phải nhập lại thông tin. Đây là cách quan sát SSO.
5. Chọn **Đăng xuất SmartCard** để kết thúc phiên IdP hiện tại. Phiên trên thiết bị khác không bị xóa bởi nút này.

Nếu IdP báo `invalid_client`, kiểm tra mã `sso-demo`, trạng thái ACTIVE và protocol OIDC trong mục Ứng dụng SSO. Client không hợp lệ bị chặn trước khi hiện form đăng nhập. Không nhập mật khẩu vào hộp thoại HTTP Basic của trình duyệt: bản BE mới đã bỏ header gây bật hộp thoại này trên `/oauth2/authorize` và hiển thị lỗi cấu hình bằng tiếng Việt.

Chưa đăng nhập mà truy cập `/workspace` thì quay về trang đăng nhập `/`. Sau khi đăng nhập, tải `/` sẽ chuyển tới `/workspace`. Việc thu hồi phiên trung tâm vẫn được kiểm tra qua UserInfo; trang dịch vụ không hiển thị hồ sơ trước khi kiểm tra thành công.

Chưa tự đăng ký client vào dữ liệu thật hoặc thay mật khẩu quản trị. Không có tài khoản demo được tự tạo ở hệ thống thật.

## Chạy demo riêng bằng Node

Sau khi BE và web IdP đã được cập nhật và client đã đăng ký:

```powershell
cd D:\ATBM-SYSTEM\backend\sso-demo
$env:IDP_ISSUER = 'http://localhost:8787'
$env:DEMO_ORIGIN = 'http://localhost:3001'
$env:OIDC_CLIENT_ID = 'sso-demo'
.\run.ps1
```

Các dòng trong `.env.example` là cấu hình tham khảo; server đọc biến môi trường, không tự nạp file.env. `IDP_ISSUER` phải khớp issuer BE và metadata Discovery. Nếu IdP dùng HTTPS/domain khác, đặt đúng URL đó và dùng HTTPS cho demo; không tắt kiểm tra chứng chỉ. Với client CONFIDENTIAL, thêm `OIDC_CLIENT_SECRET` ở môi trường máy chủ; vẫn bắt buộc PKCE.

## Luồng

```mermaid
sequenceDiagram
    participant Browser as Trình duyệt
    participant Demo as Demo 3001
    participant IdP as SmartCard
    Browser->>Demo: Đăng nhập
    Demo-->>Browser: Chuyển tới authorize, state/nonce/PKCE
    Browser->>IdP: Cookie SSO hoặc đăng nhập + MFA
    IdP-->>Browser: Callback với code + state
    Browser->>Demo: Callback
    Demo->>IdP: Đổi code + verifier lấy token
    Demo->>IdP: JWKS, UserInfo
    Demo-->>Browser: Cookie phiên riêng và hồ sơ
```

`server.js` giữ token ở máy chủ, trình duyệt giữ cookie phiên mờ HttpOnly. `oidc.js` dùng thư viện crypto chuẩn của Node để kiểm tra RS256/JWKS, issuer, audience, thời gian, nonce và at_hash. State gắn với cookie luồng và chỉ dùng một lần. Tên cookie riêng theo clientId để có thể chạy nhiều demo cùng hostname mà không ghi đè phiên nhau.

Đăng xuất ứng dụng chỉ xóa phiên demo. Đăng xuất trung tâm dùng ID Token hint theo RP-initiated logout; Access/Refresh Token không trả trong JSON cho trình duyệt. Demo kiểm tra UserInfo mỗi lần tải hồ sơ và20 giây khi trang đang hiển thị để phát hiện thu hồi phiên; không có back-channel logout chủ động.

Phiên demo và yêu cầu chuyển hướng lưu trong RAM: khởi động lại demo thì mất phiên demo; không ảnh hưởng tài khoản hoặc dữ liệu thẻ. Triển khai nhiều instance cần session store dùng chung. Trước khi mở cho ứng dụng bên ngoài cần consent tường minh; bản hiện tại chỉ dành cho ứng dụng nội bộ tin cậy do quản trị viên đăng ký.

## Kiểm thử

```powershell
cd D:\ATBM-SYSTEM\backend\sso-demo
npm test
```

Phạm vi BE, cấu hình và đối chiếu tài liệu HTML: [SSO_IMPLEMENTATION.md](../docs/SSO_IMPLEMENTATION.md).
