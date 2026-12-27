# SmartCard IdP và ứng dụng demo SSO

Đối chiếu và triển khai ngày25/12/2026 theo `architecture-review-sso.html` người dùng cung cấp. Tài liệu HTML là định hướng; các số “420 test” và “đã triển khai” trong đó không được dùng làm bằng chứng cho bản source Windows này.

## 1. Thành phần đã làm

| Thành phần | Kết quả |
|---|---|
| SmartCard IdP | Bổ sung module `SmartCard-BE/src/main/java/vn/kma/idp/sso`; dùng lại tài khoản, MFA, phiên, khóa ký và DB hiện có |
| Ứng dụng riêng | `sso-demo`, Node22+, cổng3001; nút đăng nhập qua SmartCard, trang hồ sơ, đăng xuất riêng hoặc đăng xuất IdP |
| Giao diện IdP | Quản trị **Ứng dụng SSO**: tạo/cấu hình/vô hiệu hóa/đổi secret; người dùng có **Ứng dụng của tôi** để xem và thu hồi quyền |
| Web Bridge | Proxy Discovery và OAuth, giữ Cookie/Set-Cookie, redirect và WWW-Authenticate; form-urlencoded chỉ cho đường dẫn giao thức |
| CSDL | Không thêm migration. Source hiện có **45 bảng vật lý** theo V1–V10; catalog API quản trị vẫn42 bảng. Con số42 trong HTML không phải số bảng vật lý hiện tại |

Phần thẻ, AES, RSA/APDU và Agent18787 giữ luồng xác thực hiện có. Ứng dụng demo không gửi PIN, không nạp file.bin và không kết nối cổng9025.

## 2. Luồng đăng nhập

```mermaid
sequenceDiagram
    participant User as Trình duyệt
    participant RP as Demo 3001
    participant IdP as SmartCard 8787
    participant DB as MySQL
    User->>RP: Chọn đăng nhập
    RP-->>User: Chuyển tới authorize, state/nonce/PKCE
    User->>IdP: GET authorize, cookie SSO nếu có
    IdP->>DB: Client, redirect URI, scope, phiên
    alt Chưa có phiên hợp lệ
        IdP-->>User: Trang đăng nhập SmartCard
        User->>IdP: Mật khẩu/thẻ/Passkey và MFA theo chính sách
        IdP-->>User: Cookie SSO HttpOnly, quay lại authorize
    end
    IdP-->>User: Redirect callback với code và state
    User->>RP: Callback
    RP->>IdP: POST token, code + verifier
    IdP-->>RP: ID/Access Token, Refresh Token nếu được phép
    RP->>IdP: JWKS, UserInfo
    RP-->>User: Phiên demo riêng và thông tin hồ sơ
```

RP kiểm tra state/cookie luồng trước khi đổi code; kiểm tra chữ ký RS256, issuer, audience, thời gian, nonce và at_hash trước khi tạo phiên. Backend IdP ký token bằng **khóa ký IdP hiện có**, khác với khóa RSA trên thẻ dùng ký challenge đăng nhập.

Đăng xuất riêng demo vẫn giữ phiên IdP: chọn đăng nhập lại thì authorize nhận cookie và trả code mà không hỏi lại mật khẩu. Đăng xuất SmartCard thu hồi phiên IdP hiện tại và token liên quan; không đăng xuất mọi thiết bị của tài khoản.

## 3. Hợp đồng giao thức

| Endpoint | Xác thực / mục đích |
|---|---|
| `GET /.well-known/openid-configuration` | Public; issuer, endpoint, thuật toán, scope |
| `GET /oauth2/jwks` | Public; khóa công khai IdP có kid |
| `GET /oauth2/authorize` | Cookie SSO; kiểm tra client/URI/scope/S256; chưa đăng nhập thì chuyển tới `/login?return_to=...` |
| `POST /oauth2/token` | Form-urlencoded; code + verifier hoặc refresh token; PUBLIC không có secret, CONFIDENTIAL dùng Basic hoặc secret_post |
| `GET/POST /oauth2/userinfo` | Bearer Access Token OIDC; kiểm tra phiên/tài khoản/client/link còn hiệu lực và trả claim theo scope |
| `POST /oauth2/introspect` | Confidential client; chỉ kiểm tra token thuộc chính client |
| `POST /oauth2/revoke` | Client sở hữu token; thu hồi refresh family hoặc phiên ứng dụng của access token |
| `GET/POST /oauth2/logout` | ID Token hint có chữ ký và post-logout URI đã đăng ký; thu hồi phiên, xóa cookie, trả state |

Các API quản trị dùng Bearer API nội bộ: `/api/v1/sso/clients`, `/{id}`, `/{id}/rotate-secret`. Quyền mới: `sso.client.read`, `sso.client.manage`; thao tác ghi cần AAL2 gần đây và áp dụng chính sách step-up nếu được cấu hình. Client ID và loại client không đổi sau khi tạo; PATCH hỗ trợ sửa một phần. Đổi cấu hình thu hồi các quyền/token ứng dụng hiện tại để cấp lại theo cấu hình mới.

Người dùng xem/thu hồi quyền của chính mình qua `GET /api/v1/me/consents` và `DELETE /api/v1/me/consents/{applicationId}`.

## 4. Trạng thái và ràng buộc

| Dữ liệu | Nơi lưu và vòng đời |
|---|---|
| Cookie `kma_sso` | Token mờ HttpOnly, SameSite=Lax; DB chỉ lưu SHA-256 trong `idp_session.session_id_hash`; tối đa8 giờ và vẫn chịu idle timeout hiện có |
| Authorization code | Ngẫu nhiên, DB lưu hash; hạn**2 phút**, một lần, ràng buộc client/redirect/PKCE/session |
| OIDC Access/ID Token | JWT RS256,5 phút, audience=clientId, phân biệt `token_use=access/id`; không có quyền quản trị API |
| Refresh token | Ngẫu nhiên, lưu hash, gắn application/session/family; chỉ cấp với offline_access và grant phù hợp; xoay vòng, phát hiện dùng lại |
| Secret confidential | Ngẫu nhiên256-bit, chỉ trả một lần, lưu BCrypt. Đổi secret thu hồi secret cũ ngay |
| Phiên ứng dụng | `session_client` được kiểm tra cùng phiên IdP; thế hệ link mới ngăn token đã thu hồi có hiệu lực trở lại sau lần đăng nhập khác |
| Phiên RP demo | RAM máy chủ Node; cookie riêng theo clientId; Access/Refresh Token không trả trong JSON cho trình duyệt. Đổi code và refresh thực hiện ở máy chủ |

Token API nội bộ tiếp tục có audience `kma-idp-api`. Token OIDC không gọi được API quản trị; token API hoặc ID Token không dùng thay Access Token tại UserInfo. Refresh token của ứng dụng không được dùng tại endpoint refresh nội bộ.

Theo lựa chọn trong HTML, consent hiện tự ghi nhận cho **ứng dụng nội bộ tin cậy đã được quản trị viên đăng ký**. Có trang xem/thu hồi nhưng chưa có màn hình hỏi đồng ý từng scope; `prompt=consent` trả `consent_required` thay vì giả vờ đã hỏi người dùng. Không mở đăng ký client công khai hoặc dùng cho ứng dụng ngoài trước khi bổ sung consent tường minh.

PKCE S256 được bắt buộc cho cả public và confidential, chặt hơn mức khuyến nghị tối thiểu trong HTML. Không có implicit flow, password grant hay PKCE plain. Chỉ nhận redirect URI khớp chính xác, HTTPS hoặc HTTP loopback của lab; URI không hợp lệ trả lỗi tại IdP, không chuyển hướng ra ngoài.

## 5. Bản đồ source

| Nhóm | File / hàm chính |
|---|---|
| Giao thức | `sso/OidcController.java`; `SsoService.authorize/token/userInfo/introspect/revoke/logout` |
| Token | `sso/OidcTokens.issue/verify`; dùng Nimbus và `security/Keys`; dùng lại kiểm tra cấu trúc JSON nghiêm ngặt từ `JwtService` |
| Dữ liệu | `sso/SsoRepository`: phiên, scope, consent, phiên ứng dụng; dùng các bảng sẵn có |
| Client | `sso/SsoClientService.save/rotate/disable`; `SsoManagementController` kiểm tra quyền và AAL2 |
| Cookie | `AuthService.issueSession` tạo token phiên; `SsoSessionCookieAdvice` bỏ token thô khỏi JSON, đặt cookie; `SessionController.logout` xóa cookie |
| Bảo vệ | `SecurityConfiguration`, `SessionGuard`, `RateLimitFilter`, `PermissionCatalog`; token protocol có verifier riêng, không đi qua verifier API |
| FE | `main.jsx` nhận kết quả xác thực, quay lại authorize; `sso.js` chỉ chấp nhận return_to cùng origin và đúng endpoint; `api.js` dùng credentials same-origin |
| Proxy | `SmartCard-FE/.../WebApplication.java`, `vite.config.js`, `deploy/nginx-smartcart.conf` |
| RP | `sso-demo/server.js`: state/session/callback; `oidc.js`: xác minh và gộp yêu cầu refresh đồng thời; `public/`: giao diện |

Đồng thời sửa khai báo nhãn trạng thái RETURNED tham chiếu biến ngoài phạm vi để UI khởi tạo đúng.

## 6. Chạy trên hệ thống của bạn

Xem [sso-demo/README.md](../sso-demo/README.md) để đăng ký client và chạy từng bước. Lệnh opt-in tại thư mục backend:

```powershell
docker compose -f compose.yaml -f compose.override.yaml -f compose.sso-demo.yaml up -d --build
```

File bổ sung dùng HTTP localhost cho lab, issuer `http://localhost:8787`, demo3001, cookie Secure=false. **Không triển khai file lab này lên production.** Bản cấu hình thông thường vẫn giữ issuer/domain hiện tại, Secure=true mặc định. Production cần HTTPS, issuer chính xác và session store dùng chung cho RP nếu chạy nhiều instance.

Lượt triển khai này không đăng ký client vào MySQL thật, không thay tài khoản/mật khẩu người dùng, không cài lại applet. Thử trình duyệt dùng tài khoản và database H2 dùng một lần; các tiến trình test được dừng sau kiểm chứng.

## 7. Kiểm chứng thực tế

Cập nhật lượt MySQL thật và UI ngày 26/12/2026: [SMARTCARD_SSO_TEST_REVIEW.md](SMARTCARD_SSO_TEST_REVIEW.md). Bảng dưới ghi các bộ đã đạt; lượt MySQL thật chưa hoàn tất và không được tính là đạt.

| Bộ kiểm chứng của lượt này | Kết quả |
|---|---|
| SSO qua MockMvc + Spring Security + H2 | **146/146 bước đạt**, gồm thẻ → SSO và đồng thời; giữ nguyên45 bảng vật lý |
| Hồi quy BE hiện có | **383 bước đạt** |
| FE Node test | **250/250 đạt**; Vite build đạt, gồm hồi quy hiển thị phiên hết hạn |
| Java Web Bridge | Biên dịch đạt; **25 bước API đạt** |
| RP demo Node | **32/32 đạt**, gồm nhiều tab, gián đoạn refresh/logout, JWKS rotation |
| Browser end-to-end | Đăng nhập/callback/hồ sơ, logout riêng, dùng lại SSO, logout trung tâm và yêu cầu đăng nhập lại: đạt |
| Compose bổ sung | `docker compose ... config --quiet` đạt; chưa build/chạy stack MySQL thật |

- BE: `SsoFlowChecks` chạy MockMvc, Spring Security và H2 tách biệt; kết quả tại `SmartCard-BE/target/sso-results.json`. Bao gồm quyền client/AAL2, cookie không lộ JSON, redirect sai, S256, code hết hạn/dùng lại, tách audience, refresh/thu hẹp scope/reuse, secret, introspection, consent và logout.
- Hồi quy BE: chạy lại `IntegrationChecks` hiện có; log `target/sso-regression.log`.
- FE: Node test + Vite build; Java bridge biên dịch và chạy `FrontendApiChecks` từ JAR cache.
- Demo: `npm test` kiểm tra chữ ký/claim/nonce/at_hash, PKCE mẫu RFC, callback giả, endpoint/Host/CSRF, giới hạn phản hồi và gộp refresh đồng thời.
- Trình duyệt thật của phiên làm việc: demo3001 → IdP thử nghiệm8788 → nhập tài khoản H2 → callback và hồ sơ; đăng xuất riêng → vào lại không hỏi mật khẩu; đăng xuất IdP → vào lại phải đăng nhập. Đây không phải kiểm thử trên MySQL/Oracle/thẻ thật.

Maven test trong môi trường này từng thiếu cache Surefire. Bằng chứng BE của lượt này là chạy trực tiếp các harness đã biên dịch với các dependency cache, không gọi kết quả đó là một lượt Maven test hoàn chỉnh. Chưa chạy stack Docker/MySQL/HTTPS production, rate limit phân tán hoặc back-channel logout. Demo phát hiện thu hồi qua UserInfo mỗi lần tải và định kỳ20 giây khi trang đang hiển thị.

Chạy kiểm thử trong môi trường có dependency Maven đầy đủ:

```powershell
cd SmartCard-BE
mvn -Djava.version=21 -Dtest=SsoFlowTest test
cd ..\SmartCard-FE
npm test
npm run build
cd ..\sso-demo
npm test
```

Tham chiếu giao thức: [OpenID Connect Core](https://openid.net/specs/openid-connect-core-1_0.html), [PKCE — RFC7636](https://www.rfc-editor.org/rfc/rfc7636). Triển khai này chưa được chứng nhận OpenID và không dùng nhãn “OAuth2.1 hoàn chỉnh”.
