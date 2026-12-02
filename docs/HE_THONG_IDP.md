# Tài liệu phân tích và kiến trúc hệ thống KMA Identity

Phiên bản tài liệu: 24/11/2026

## 1. Mục tiêu tài liệu

Tài liệu mô tả:

- kiến trúc hệ thống hiện tại;
- luồng xử lý từ tạo tài khoản đến đăng nhập;
- dữ liệu, RBAC, phiên đăng nhập, khóa ký và audit;
- trạng thái tích hợp WebAuthn/FIDO2 hiện có;
- hướng phát triển USB/NFC security key FIDO2;
- rủi ro, giả định và tiêu chí chấp nhận.

Tài liệu tập trung vào hệ thống Identity & Access Management đang triển khai trong workspace.

## 2. Tổng quan hệ thống

KMA Identity là hệ thống quản lý định danh và truy cập gồm:

- backend Spring Boot cung cấp REST API;
- frontend React/Vite;
- web bridge Java phục vụ giao diện và proxy phía nội bộ;
- MySQL lưu dữ liệu nghiệp vụ;
- Nginx làm reverse proxy ngoài;
- Docker Compose chạy backend, frontend bridge, MySQL và MailHog;
- Java 25 làm runtime chính.

Truy cập public đi qua:

```text
Người dùng
  -> HTTPS Nginx
     -> /       -> Web Bridge :8787
     -> /api/*  -> Backend :8080
     -> /oauth2/* -> Backend :8080
     -> /bridge/* -> Web Bridge :8787
```

Backend và web bridge chỉ bind loopback hoặc mạng Docker. Nginx giữ vai trò TLS và route duy nhất phía public.

### 2.1 Công nghệ hiện tại

| Thành phần | Công nghệ |
|---|---|
| Backend | Java 25, Spring Boot 3.5, Spring Security |
| Persistence | MySQL 8.4, Flyway, JPA/JDBC |
| Frontend | React 19, Vite 6 |
| Web bridge | Java HttpServer |
| Container | Docker Compose |
| Reverse proxy | Nginx |
| Mail lab | MailHog |
| JWT | Nimbus JOSE/JWT, RS256 |
| TOTP | JDK HMAC-SHA1, RFC 6238 |
| Password | BCrypt |
| WebAuthn | WebAuthn4J |
| Smart card | JavaCard applet + PC/SC/Simulator |

## 3. Kiến trúc logic

```mermaid
flowchart TB
    Browser[Trình duyệt người dùng] --> Nginx[Nginx 80/443]
    Nginx --> Web[Web Bridge]
    Nginx --> API[Backend API]
    Web --> API
    API --> MySQL[(MySQL)]
    API --> Mail[Outbox -> MailHog SMTP]
    API --> Audit[(Audit Log)]
    API --> Keys[Signing Key Storage]
    Web --> CardBridge[PC/SC hoặc Simulator]
    Browser --> Authenticator[Passkey/USB/NFC Security Key]
```

### 3.1 Backend

Backend có các domain chính:

- account;
- identity/person;
- credential;
- authentication;
- session;
- RBAC;
- organization/application;
- signing key;
- audit/outbox;
- management API.

Các package Java tương ứng:

- `account`: tạo tài khoản, kích hoạt, password đầu tiên, recovery;
- `auth`: password, OTP, smart card, session, refresh token;
- `credential`: TOTP, WebAuthn, smart card credential;
- `rbac`: role, permission, role assignment;
- `session`: profile, session, logout;
- `security`: JWT, filter, AAL, signing key;
- `audit`: audit log và email outbox;
- `management`: resource browsing và overview.

### 3.2 Frontend

Frontend quản lý:

- đăng nhập password;
- Email OTP;
- thẻ thông minh;
- kích hoạt tài khoản;
- khôi phục tài khoản;
- MFA/TOTP;
- tài khoản;
- vai trò và quyền;
- phiên đăng nhập;
- khóa ký;
- dữ liệu hệ thống.

API client mặc định truyền Bearer access token và hỗ trợ refresh khi gặp phiên hết hạn.

### 3.3 Lưu trữ

Dữ liệu chính nằm trong MySQL. Các bảng quan trọng:

- `account`, `identity`, `person`;
- `credential`;
- `password`, TOTP và WebAuthn được biểu diễn dưới `credential`;
- `totp_credential`;
- `webauthn_credential`;
- `smart_card_credential`;
- `idp_session`;
- `refresh_token`;
- `authentication_transaction`;
- `account_activation_token`;
- `recovery_code`;
- `role`, `permission`, `role_permission`;
- `account_role_assignment`;
- `audit_log`;
- `outbox_event`;
- `signing_key`.

MySQL được mount bằng Docker volume. Signing key và encryption key hiện được persist qua thư mục `.local` nếu chạy local lab.

## 4. Mô hình tài khoản

Một tài khoản gắn với:

- một `identity`;
- một `person`;
- nhiều `credential`;
- nhiều role assignment;
- nhiều phiên đăng nhập.

Trạng thái account quan trọng:

- `PENDING_ACTIVATION`: mới tạo hoặc đang reset/recovery;
- `ACTIVE`: đã kích hoạt;
- `LOCKED`: bị khóa;
- không thể đăng nhập khi account không active hoặc khóa chưa hết hạn.

Credential type hiện được hỗ trợ:

- `PASSWORD`;
- `TOTP`;
- `SMART_CARD`;
- `WEBAUTHN`;
- `OTP` là giao dịch đăng nhập tạm thời, không phải credential lâu dài.

## 5. Luồng tạo tài khoản

```mermaid
sequenceDiagram
    actor Admin
    participant UI
    participant API
    participant DB
    participant Mail as MailHog/SMTP

    Admin->>UI: Tạo tài khoản
    UI->>API: POST /api/v1/accounts
    API->>API: Kiểm tra account.create
    API->>DB: Tạo person, identity, account PENDING_ACTIVATION
    Admin->>UI: Gửi lời mời kích hoạt
    UI->>API: POST /api/v1/accounts/{id}/activation-invite
    API->>DB: Tạo activation token đã hash
    API->>Mail: Xếp outbox EMAIL
    Mail-->>User: Gửi mã kích hoạt
```

Luồng tạo tài khoản:

1. Quản trị viên nhập username, display name và email.
2. Backend tạo `person`, `identity`, `account`.
3. Account mới có trạng thái `PENDING_ACTIVATION`.
4. Quản trị viên gửi lời mời kích hoạt.
5. Backend tạo activation token ngẫu nhiên, lưu SHA-256 của token trong database.
6. Token thô được gửi qua email hoặc hiển thị trong local lab.
7. Token hết hạn sau 30 phút.

Admin không được kích hoạt tài khoản qua thao tác trực tiếp mặc định. Kích hoạt phải đi qua token.

## 6. Luồng kích hoạt tài khoản và tạo mật khẩu lần đầu

```mermaid
sequenceDiagram
    actor User
    participant UI
    participant API
    participant DB

    User->>UI: Nhập activation token
    UI->>API: POST /api/v1/auth/activate
    API->>DB: Kiểm tra và tiêu thụ token
    API-->>UI: enrollmentToken
    UI->>API: POST /api/v1/auth/enrollment/password/set
    API->>API: Kiểm tra độ mạnh và xác nhận password
    API->>DB: Lưu BCrypt password
    UI->>API: POST /api/v1/auth/enrollment/totp/setup
    API-->>UI: TOTP secret và QR
    User->>UI: Nhập mã Authenticator
    UI->>API: POST /api/v1/auth/enrollment/totp/verify
    API->>DB: Kích hoạt TOTP, account ACTIVE
    API-->>UI: Access token, refresh token, recovery codes
```

Luồng hiện tại yêu cầu:

1. activation token hợp lệ;
2. tạo password mới;
3. xác nhận password;
4. thiết lập TOTP;
5. xác minh mã TOTP;
6. hệ thống kích hoạt account;
7. tạo recovery codes một lần.

Yêu cầu password:

- tối thiểu 14 ký tự;
- tối đa 72 ký tự;
- có chữ hoa;
- có chữ thường;
- có số;
- có ký tự đặc biệt.

Password được lưu bằng BCrypt; mật khẩu không được lưu plaintext.

Luồng chưa hoàn tất:

- không cho gọi TOTP setup trước khi password được tạo;
- enrollment transaction chỉ được dùng một lần;
- recovery luồng khác có thể reset MFA mà không yêu cầu tạo password lại.

## 7. Luồng đăng nhập password

```mermaid
sequenceDiagram
    actor User
    participant UI
    participant API
    participant DB

    User->>UI: Username + password
    UI->>API: POST /api/v1/auth/password
    API->>DB: Kiểm tra account và credential
    API->>API: BCrypt verify
    alt User chưa đăng ký TOTP
        API-->>UI: requiresEnrollment
        UI->>User: Thiết lập TOTP
    else User đã có TOTP
        API-->>UI: requiresMfa
        UI->>User: Nhập mã TOTP
        User->>API: POST /api/v1/auth/mfa/totp/verify
    end
    API->>DB: Tạo idp_session + refresh_token
    API-->>UI: access/refresh token
```

Chi tiết:

- kiểm tra account active;
- kiểm tra credential password active;
- sai mật khẩu tăng failed login;
- sau 5 lần sai tài khoản bị khóa;
- nếu đã có TOTP thì password là primary factor, TOTP tạo AAL2;
- tài khoản admin bắt buộc MFA;
- session tạo với `authentication_level=AAL2` khi phương thức là `PASSWORD+TOTP`.

## 8. Email OTP

Luồng:

1. Người dùng nhập username.
2. Backend tìm account và email.
3. Backend tạo OTP 6 chữ số.
4. OTP được BCrypt hash trong authentication transaction.
5. Email được xếp vào `outbox_event`.
6. Outbox worker gửi qua SMTP.
7. MailHog tiếp nhận email trong môi trường lab.
8. Người dùng nhập OTP để xác minh.

Email OTP hiện là phương thức đăng nhập thay thế, không phải passkey. Mã hiện bị giới hạn bởi transaction expiry và failed attempts.

Trong production nên thay đổi:

- dùng SMTP thực;
- tăng giới hạn rate;
- dùng OTP 1 lần có thời gian ngắn;
- chống enumeration username/email;
- audit delivery và verification;
- xem xét OTP chỉ dùng khi recovery hoặc bước bổ sung thay vì primary login.

## 9. Luồng smart card hiện tại

Smart card hiện tại không phải FIDO2. Luồng là challenge-response RSA riêng:

1. Backend nhận username và card identifier.
2. Backend tạo challenge ngẫu nhiên có prefix.
3. Web bridge hoặc card applet ký challenge bằng RSA private key.
4. Backend xác minh chữ ký bằng public key SPKI đã đăng ký.
5. Challenge chỉ được dùng một lần.
6. Backend tạo session.

Đặc điểm:

- sử dụng RSA 2048/3072/4096 tùy hành vi đăng ký;
- sử dụng `SHA256withRSA`;
- transport hỗ trợ `SIMULATOR` và `PCSC`;
- production không cho phép simulator;
- PIN được quản lý trong applet và PC/SC bridge.

Luồng này có thể tồn tại song song với FIDO2, nhưng không nên tái sử dụng làm tên giao thức chung.

## 10. Luồng WebAuthn/FIDO2 backend hiện có

Backend đã có implementation WebAuthn cơ bản:

- registration options;
- registration verification;
- authentication options;
- authentication assertion;
- lưu public key COSE;
- lưu credential ID/hash;
- lưu sign counter;
- lưu backup eligible/state;
- lưu RP ID;
- yêu cầu UV;
- tạo session `WEBAUTHN_UV` ở AAL2.

Các endpoint:

```text
POST /api/v1/me/webauthn/registration/options
POST /api/v1/me/webauthn/registration/verify
POST /api/v1/auth/webauthn/options
POST /api/v1/auth/webauthn/verify
```

Luồng đăng ký:

1. Session đã đăng nhập phải có AAL2 gần đây.
2. Backend tạo challenge và user handle.
3. Frontend gọi `navigator.credentials.create({publicKey})`.
4. Authenticator tạo key pair và xác nhận UV/PIN.
5. Browser gửi attestationObject và clientDataJSON.
6. Backend kiểm tra origin, RP ID, challenge, UV, kiểu attestation và signature.
7. Backend lưu credential public key.

Luồng đăng nhập:

1. Frontend gửi username và yêu cầu authentication options.
2. Backend tạo challenge.
3. Browser gọi `navigator.credentials.get({publicKey})`.
4. USB/NFC security key thực hiện xác thực và ký assertion.
5. Backend kiểm tra origin, RP ID, challenge, signature, UV và sign counter.
6. Backend tạo session AAL2 `WEBAUTHN_UV`.

### 10.1 UI và giới hạn còn lại

Frontend hiện đã có:

- đăng ký Passkey/Security Key từ `Bảo mật của tôi`;
- lựa chọn riêng external Security Key (USB/NFC) qua WebAuthn `cross-platform`;
- username + đăng nhập Passkey;
- hiển thị credential/transport/AAGUID và thao tác đổi tên/thu hồi;
- hướng dẫn USB/NFC, timeout và thông báo lỗi browser;
- xác nhận session WebAuthn được tạo ở AAL2.

Các giới hạn còn lại:

- đã có click-based discoverable/passwordless login không cần username;
- chưa có conditional/autofill mediation hoặc browser E2E;
- chưa nghiệm thu security key vật lý qua USB/NFC;
- chưa có policy hardware-only hoặc backup passkey.

### 10.2 Giới hạn server hiện tại

- chỉ hỗ trợ ES256 trong registration;
- attestation bắt buộc `none`;
- username-based authentication dùng allowCredentials; discoverable authentication không gửi allowCredentials;
- transports và authenticator attachment được nhận từ browser làm metadata hiển thị, không dùng làm bằng chứng bảo mật;
- resident-key metadata có thể null nếu browser không trả credProps;
- NFC/USB được chọn và điều phối bởi browser/hệ điều hành; ứng dụng không truy cập CTAP/NFC trực tiếp;
- discoverable verify cần userHandle duy nhất, credential cùng account còn active, account active và UV; session thành công là AAL2;
- chưa có browser E2E hoặc xác minh USB/NFC trên phần cứng;
- chưa có attestation policy nâng cao;
- chưa có EdDSA (`-8`) vì verifier chỉ cho phép ES256 (`-7`).

## 11. Luồng session

```mermaid
sequenceDiagram
    participant UI
    participant API
    participant DB

    UI->>API: Bearer access token
    API->>API: Xác minh JWT RS256
    API->>DB: Kiểm tra session ACTIVE
    API->>DB: Nạp quyền hiện tại từ role
    API-->>UI: Cho phép từ chối operation
```

Access token:

- RS256;
- expiry 5 phút;
- có `sid`, `sub`, `acr`, `amr`, `permissions`;
- quyền trong JWT được nạp lại từ database khi request.

Refresh token:

- opaque token;
- lưu hash;
- rotation mỗi lần refresh;
- reuse bị phát hiện;
- rotate một token cũ có thể thu hồi token family;
- session idle timeout 30 phút mặc định;
- session hết hạn tối đa 8 giờ.

Mức xác thực:

- `AAL1`: password hoặc phương thức đơn yếu tố;
- `AAL2`: password+TOTP, WebAuthn UV, hoặc smart card trong implementation hiện.
- thao tác nhạy cảm yêu cầu `recentAal2` trong 5 phút.

Các thao tác AAL2:

- tạo/sửa vai trò;
- thay đổi permission;
- gán/thu hồi role;
- xoay/thu hồi signing key;
- reset MFA;
- thay đổi credential.

## 12. RBAC

Mô hình:

```text
Account -> AccountRoleAssignment -> Role -> RolePermission -> Permission
```

Role assignment có thể scope theo:

- toàn hệ thống;
- organization;
- application.

Chính sách:

- permission được kiểm tra backend;
- database grant là nguồn quyền có thẩm quyền;
- quyền trong JWT chỉ cache;
- request protected operation reload effective permissions;
- role SUPER_ADMIN không được tạo/sửa qua API role thường;
- privileged account được bảo vệ khỏi thao tác của actor không đủ quyền;
- không được cấp quyền cao hơn quyền actor đang sở hữu.

Danh mục permission hiện có:

- `idp.manage`;
- `role.read`, `role.create`, `role.update`, `role.assign`;
- `permission.read`;
- `account.create`, `account.lock`, `account.unlock`;
- `credential.manage`;
- `session.revoke`;
- `account.activate_invite`;
- `account.mfa.reset`;
- `key.read`, `key.rotate`.

## 13. Signing key lifecycle

Signing key được dùng cho JWT RS256:

- trạng thái `ACTIVE`;
- trạng thái `NEXT`;
- trạng thái `RETIRED`;
- trạng thái `REVOKED`.

Luồng chuẩn:

1. `prepare` tạo key kế tiếp.
2. `rotate` kích hoạt NEXT.
3. key ACTIVE cũ chuyển RETIRED với overlap.
4. revoke key RETIRED nếu không còn được dùng.

Các thao tác rotate/revoke yêu cầu AAL2 gần đây.

## 14. Mail và outbox

MailHog dùng làm SMTP lab:

- SMTP `mailhog:1025`;
- MailHog UI `127.0.0.1:8025`;
- outbox polling mặc định 1 giây;
- payload email được seal bằng SecretBox;
- worker claim, retry và dead-letter theo attempt.

Production cần:

- SMTP riêng;
- TLS/STARTTLS;
- authentication;
- sender domain verified;
- retry policy;
- monitoring;
- secrets management.

## 15. WebAuthn, FIDO2 và NFC

### 15.1 Mối quan hệ

FIDO2 gồm:

- WebAuthn là API trình duyệt;
- CTAP2 là protocol giao tiếp với authenticator.

Một security key có thể kết nối qua:

- USB;
- NFC;
- BLE tùy model.

WebAuthn không mở trực tiếp HTTP/NFC cho backend. Browser/platform đóng vai trò trung gian. Vì vậy không triển khai NFC qua Java bridge như smart card PC/SC nếu mục tiêu là FIDO2.

### 15.2 USB security key

Hành vi:

1. Người dùng cắm key USB.
2. Trình duyệt hiển thị lựa chọn authenticator.
3. User verification có thể là PIN hoặc biometric tùy key.
4. CTAP2 giao tiếp với key.
5. Key ký challenge.
6. WebAuthn server xác minh assertion.

Phù hợp:

- quản trị viên;
- tài khoản nhạy cảm;
- máy làm việc cố định;
- mô hình enterprise.

### 15.3 NFC security key

Hành vi:

1. Người dùng mở trang HTTPS trên mobile/desktop hỗ trợ.
2. Trình duyệt yêu cầu WebAuthn.
3. Người dùng chạm/thấy key NFC.
4. OS/browser chuyển CTAP2 qua NFC.
5. Backend xác minh như authentication WebAuthn bình thường.

Điều kiện:

- nền tảng và browser phải hỗ trợ NFC/WebAuthn;
- key phải hỗ trợ FIDO2 NFC;
- domain phải HTTPS;
- chưa phải mọi desktop browser đều hỗ trợ NFC native;
- desktop có thể dùng điện thoại làm bridge hoặc USB thay thế.

### 15.4 Passkey/roaming/discoverable credential

Hai mô hình:

1. non-resident credential:
   - backend gửi allowCredentials;
   - người dùng nhập username;
   - phù hợp passwordless two-factor hoặc second factor.

2. discoverable credential/passkey:
   - `residentKey=require`;
   - `requireResidentKey=true` nếu dùng phiên bản protocol cũ;
   - `authenticatorAttachment=cross-platform` hoặc `platform`;
   - browser tìm credential mà không cần username;
   - backend nhận `userHandle` thay cho username.

Trạng thái hiện tại:

- MFA Passkey vẫn hỗ trợ đăng nhập có username;
- giao diện có thể đăng ký resident credential bằng `residentKey=require`;
- click-based passwordless không gửi username hoặc `allowCredentials`; backend map userHandle qua bảng lookup có unique constraint, kiểm tra credential/account và yêu cầu UV;
- password, TOTP/email OTP và account recovery tiếp tục là fallback;
- conditional/autofill UI, browser E2E và rollout theo eligibility policy còn là công việc tiếp theo.

## 16. Thiết kế extension đề xuất

### 16.1 Credential policy

Mở rộng dữ liệu:

```text
credential
- credential_type=WEBAUTHN
- credential_name
- status
- last_used_at

webauthn_credential
- aaguid
- transports
- credential_name
- resident/discoverable
- attestation_format
- backup_eligible
- backup_state
- sign_count
- device_type
- user_verification_level
- revoked_at
```

Nên lưu:

- tên do người dùng đặt;
- loại: security key/phone/passkey;
- transport: usb/nfc/internal;
- AAGUID;
- ngày đăng ký;
- lần dùng gần nhất;
- backup status.

Không lưu private key.

### 16.2 Registration API

Flow mong muốn:

```text
POST /api/v1/me/webauthn/registration/options
POST /api/v1/me/webauthn/registration/verify
GET  /api/v1/me/credentials
DELETE /api/v1/me/credentials/{id}
```

Registration options nên cho phép:

- `attestation=none` hoặc enterprise policy;
- `residentKey=preferred/required`;
- `authenticatorSelection.userVerification=required`;
- `authenticatorSelection.userPresent=true`;
- exclude existing credentials;
- timeout 120 giây.

Frontend:

```javascript
const options = await api.call(
  "POST",
  "/api/v1/me/webauthn/registration/options",
  {}
);

const credential = await navigator.credentials.create({
  publicKey: options.publicKey
});

await api.call(
  "POST",
  "/api/v1/me/webauthn/registration/verify",
  {
    transactionToken: options.transactionToken,
    attestationObject: toBase64Url(credential.response.attestationObject),
    clientDataJSON: toBase64Url(credential.response.clientDataJSON)
  }
);
```

Backend giữ nguyên transaction challenge và verify.

### 16.3 Login API

MFA mode:

```text
POST /api/v1/auth/webauthn/options
POST /api/v1/auth/webauthn/verify
```

Passwordless:

```text
POST /api/v1/auth/webauthn/discoverable/options
POST /api/v1/auth/webauthn/discoverable/verify
```

Đối với discoverable credential:

- không gửi allowCredentials;
- credential ID được lấy từ authenticator assertion;
- userHandle được map tới account;
- bắt buộc UV;
- tạo AAL2;
- chống account ambiguity bằng map credential an toàn.

### 16.4 Sign counter

Giữ sign counter:

- reject counter backward nếu token validator biết;
- nếu both old and new counter are 0, không suy ra clone;
- clone detection chỉ dựa vào counter không tin cậy hoàn toàn;
- log anomaly và dùng UV/recovery.

Không tự động thu hồi credential khi counter regress. Thực hiện warning/step-up đầu tiên.

### 16.5 Backup passkey

Nếu cho phép passkey đồng bộ:

- ghi `backupEligible`;
- ghi `backupState`;
- không coi passkey sync mặc định mạnh bằng hardware-only key;
- policy có thể yêu cầu hardware-only cho admin;
- cho phép ràng buộc role AAL:
  - admin: USB/NFC hardware key, UV required;
  - staff: passkey hoặc TOTP;
  - guest: platform passkey.

### 16.6 Attestation

Hiện tại:

- attestation `"none"`;
- phù hợp privacy và deployment đầu;
- không chứng minh loại authenticator.

Enterprise nên thêm:

- attestation policy;
- AAGUID allowlist;
- FIDO Metadata Service;
- attestation format `packed`, `tpm`, `android-key`, `apple`;
- reject unknown AAGUID theo policy;
- không chặn self-attestation khi cert không bắt buộc.

Không nên yêu cầu attestation cho người dùng cá nhân. Đối với admin, có thể yêu cầu hardware attestation hoặc AAGUID allowlist.

## 17. Kiến trúc mật mã đề xuất

Mỗi authenticator tạo key pair:

- private key nằm trong authenticator;
- public key lưu backend;
- server challenge ngẫu nhiên;
- assertion ký challenge + origin/rpId + flags;
- UV flag chứng minh người dùng xác thực;
- attacker không thu được private key.

Hai loại UV:

- PIN tại authenticator;
- fingerprint hoặc PIN của thiết bị;
- presence-only là yếu hơn UV.

AAL2 cho WebAuthn chỉ nên đặt khi:

- `UV=required`;
- authenticator proof passed;
- sign counter hợp lệ;
- credential active;
- RP ID/origin match.

## 18. Lộ trình triển khai

### Phase 1: UI và MFA Passkey

- thêm trang credential;
- nút đăng ký Passkey;
- nút login bằng Passkey;
- cho phép USB security key;
- hiển thị NFC nếu OS/browser hỗ trợ;
- thêm revoke passkey;
- test Windows/macOS/Linux Chromium.

### Phase 2: Passwordless với resident credential

- bật `residentKey`;
- hỗ trợ discoverable credential;
- login không username;
- mapping `userHandle`;
- recovery flow.

### Phase 3: Phân loại authenticator

- lưu transport;
- lưu AAGUID;
- lưu backup eligibility/state và đánh dấu verified sau assertion có chữ ký;
- policy WebAuthn theo role, có thể yêu cầu UV, chặn backup-eligible credential và yêu cầu step-up theo operation;
- chưa khẳng định hardware-only cho admin khi attestation đang là `none`;
- hardware verification/AAGUID allowlist cần attestation được xác minh và nguồn metadata authenticator đáng tin cậy.

### Phase 4: NFC enterprise

- xác định danh mục browser/phone hỗ trợ;
- support USB fallback;
- test token USB + NFC;
- test smartphone NFC;
- QR/phone cross-device fallback nếu cần.

## 19. Kịch bản NFC USB token

Ví dụ thiết bị: USB/NFC FIDO2 security key.

Đăng ký:

1. User login bằng password+TOTP.
2. Vào `Bảo mật của tôi`.
3. Chọn `Thêm security key`.
4. Cắm USB hoặc chạm NFC.
5. Nhập PIN/key UV.
6. Backend lưu public key và credential ID.

Đăng nhập:

1. User nhập username hoặc dùng discoverable passkey.
2. Browser lấy challenge.
3. Cắm key USB hoặc chạm key NFC.
4. Key xác nhận UV.
5. Browser gửi assertion.
6. Backend verify và tạo AAL2 session.

Thao tác admin:

- tạo role;
- sửa role;
- gán role;
- rotate signing key.

Tất cả yêu cầu AAL2 gần đây và có thể yêu cầu hardware credential.

## 20. Yêu cầu bảo mật

- HTTPS public bắt buộc;
- RP ID hợp lệ;
- origin đúng;
- challenge cryptographically random;
- challenge TTL ngắn;
- transaction claimed one-time;
- transaction bound to account/session;
- không accept credential của account khác;
- counter được kiểm tra;
- UV required;
- không log secret hoặc private key;
- revoke credential khi mất key;
- recovery không tạo backdoor;
- admin recovery yêu cầu kiểm tra AAL2;
- rate limit registration/authentication.

## 21. Rủi ro và biện pháp

| Rủi ro | Ảnh hưởng | Biện pháp |
|---|---|---|
| Setup WebAuthn trên HTTP | Trình duyệt không hỗ trợ WebAuthn | Cấu hình HTTPS public |
| RP ID/origin sai | Credential không hoạt động hoặc bị từ chối | Cấu hình environment và test |
| Mat security key | Mất quyền truy cập | Recovery code và phương thức dự phòng |
| Passkey đồng bộ | Security assurance thấp hơn hardware key | Phân biệt policy theo vai trò |
| NFC không được OS/browser hỗ trợ | Luồng thất bại | USB hoặc cross-device fallback |
| Credential clone | Counter không advance | Cảnh báo, UV, revoke credential |
| Attestation không phù hợp | Phức tạp privacy/quản trị | Attestation none mặc định, allowlist cho enterprise |
| Recover bypass MFA | Leo thang account | Recovery code one-time, audit, revoke session |

## 22. Tiêu chí chấp nhận

1. Người dùng đăng ký USB FIDO2 security key thành công qua HTTPS.
2. Người dùng đăng nhập bằng key USB ở mức AAL2.
3. NFC được hỗ trợ khi thiết bị/browser/key hỗ trợ.
4. Hệ thống fallback rõ ràng sang USB hoặc phương thức khác.
5. Credential bị thu hồi ngay lập tức không còn đăng nhập được.
6. Sign counter bất thường được ghi audit hoặc chặn theo policy.
7. Admin chỉ được tạo/sửa role bằng session AAL2.
8. Hardware-only policy có thể áp dụng cho role super admin.
9. Phishing origin khác không thể dùng credential.
10. Không có private key hoặc seed nào xuất hiện trong database/API/log.

## 23. Gợi ý thứ tự phát triển

1. Viết Playwright test registration và login.
2. Nghiệm thu USB key trên Windows/Chrome hoặc Edge.
3. Nghiệm thu NFC trên thiết bị/browser hỗ trợ.
4. Bổ sung browser E2E cho discoverable registration/login và kiểm tra conditional mediation.
5. Bổ sung policy hardware/passkey.
6. Bổ sung attestation/MDS khi triển khai enterprise.

## 24. Tài liệu tham khảo

- W3C Web Authentication Level 3:
  https://www.w3.org/TR/webauthn-3/
- MDN Web Authentication API:
  https://developer.mozilla.org/en-US/docs/Web/API/Web_Authentication_API
- FIDO Alliance - FIDO2 / CTAP:
  https://fidoalliance.org/specifications/
- FIDO Alliance - passkeys:
  https://fidoalliance.org/passkeys/
- Yubico - WebAuthn compatibility:
  https://developers.yubico.com/WebAuthn/WebAuthn_Browser_Support/

Các tài liệu tham khảo trên mô tả tiêu chuẩn/chức năng; implementation cụ thể vẫn phải tuân theo browser, OS và loại authenticator đang triển khai.
