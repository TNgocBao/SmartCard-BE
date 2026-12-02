# Kế hoạch phát triển tiếp theo: develop-direct

Phiên bản: 24/11/2026

Tài liệu này là hướng phát triển trực tiếp cho hệ thống KMA Identity. Mục tiêu là chuyển hệ thống từ bản lab hiện tại thành nền tảng định danh sẵn sàng vận hành, đồng thời bổ sung đăng ký và đăng nhập bằng passkey/WebAuthn trên USB và NFC.

Tài liệu bổ sung:

- [Phân tích hệ thống](/home/pvd/Desktop/IDP_SmartCart/docs/HE_THONG_IDP.md)
- [Checklist phân tích](/home/pvd/Desktop/IDP_SmartCart/docs/requirements-checklist.md)

## 1. Mục tiêu

Mục tiêu tổng thể:

1. Hoàn thiện luồng kích hoạt, MFA, session và recovery.
2. Đưa WebAuthn/FIDO2 thành phương thức xác thực chính thức trên giao diện.
3. Hỗ trợ USB security key và NFC security key theo khả năng của browser/platform.
4. Giữ smart card RSA hiện tại song song, không thay thế hoàn toàn.
5. Chuẩn hóa security policy theo vai trò.
6. Chuẩn bị production: HTTPS tên miền thật, SMTP thật, secret management, backup và monitoring.

Nguyên tắc triển khai:

- không lưu private key phía server;
- challenge phải random, thời hạn ngắn và một lần;
- action nhạy cảm yêu cầu AAL2 gần đây;
- WebAuthn và passkey chỉ hoạt động trên HTTPS;
- NFC không dựa vào endpoint tự phát triển; browser/OS phải đóng vai trò trung gian theo CTAP2;
- hardware key không bắt buộc cho mọi tài khoản ở giai đoạn đầu;
- mỗi giai đoạn phải có test có thể lặp lại trước khi sang giai đoạn kế tiếp.

## 2. Trạng thái hiện tại

### 2.1 Đã hoàn thành

- Docker Compose cho backend, web, MySQL và MailHog.
- Java 25 cho backend và web bridge.
- Nginx làm reverse proxy HTTPS.
- Tạo tài khoản `PENDING_ACTIVATION`.
- Gửi activation token qua outbox/MailHog.
- Tạo mật khẩu lần đầu.
- Thiết lập TOTP.
- Password login.
- Email OTP.
- Smart card challenge-response RSA.
- RBAC theo role/permission.
- JWT RS256, refresh token rotation.
- AAL1/AAL2 và step-up.
- Signing key lifecycle.
- Backend WebAuthn cơ bản.
- Dữ liệu WebAuthn trong MySQL.
- Recovery code.
- Audit log.

### 2.2 Còn thiếu

- giao diện đăng ký Passkey/WebAuthn;
- giao diện đăng nhập bằng Passkey/WebAuthn;
- quản lý tên, loại và trạng thái credential;
- thu hồi WebAuthn credential độc lập;
- discoverable credential/usernameless login;
- phân loại USB/NFC/platform/passkey;
- chính sách hardware-only cho admin;
- attestation/AAGUID policy;
- test browser thật với USB/NFC;
- domain thật và TLS chứng chỉ hợp lệ;
- SMTP production;
- secrets ngoài Compose defaults;
- migration database chuẩn cho metadata mới;
- monitoring và alert.

### 2.3 Tiêu chuẩn implementation

Các backend changes phải:

- chạy trong Docker;
- compile với Java 25;
- dùng Flyway migration nếu thay schema;
- không thay đổi REST response shape ngoài contract được thống nhất;
- giữ audit trail;
- không log password, OTP, private key hoặc WebAuthn secret;
- có integration test cho luồng chính.

Frontend changes phải:

- dùng API hiện có;
- thêm trạng thái loading/error rõ ràng;
- không lưu access/refresh token ngoài bộ nhớ;
- không gọi NFC hardware API trực tiếp;
- chỉ dùng WebAuthn browser API.

## 3. Kiến trúc mục tiêu

```mermaid
flowchart LR
    Browser[Browser] --> Nginx[Nginx TLS]
    Nginx --> Web[Web Bridge]
    Nginx --> API[Spring Boot API]

    Browser --> Platform[OS / Browser WebAuthn]
    Platform --> USB[USB Security Key]
    Platform --> NFC[NFC Security Key]
    Platform --> Phone[Phone/Platform Passkey]

    API --> MySQL[(MySQL)]
    API --> JWT[Signing Keys]
    API --> Mail[SMTP / MailHog]
    API --> Audit[Audit Log]

    Web --> API
```

Mô hình xác thực mục tiêu:

```text
Password/TOTP
Password/WebAuthn
Smart card/loại hình hiện có
Passkey
USB FIDO2
NFC FIDO2
Recovery code
```

Không chọn một phương thức duy nhất. Hệ thống sẽ theo policy credential + phương thức đăng nhập thay thế.

## 4. Phân giai đoạn

### Giai đoạn 0: ổn định baseline

Mục tiêu:

- khóa test baseline;
- xác định behavior hiện tại;
- reset secret mặc định;
- chuẩn hóa cấu hình production/local.

#### Công việc

1. Tạo test freeze cho password, TOTP, activation, recovery, refresh và role.
2. Ghi tài liệu environment matrix.
3. Đổi secret mặc định khỏi Compose.
4. Dùng `.env` hoặc secret store.
5. Tách profile `local` và `prod` rõ ràng.
6. Bổ sung healthcheck backend/database/mail.
7. Bổ sung database backup/restore script.
8. Kiểm tra container không chứa signing/encryption key khi build.

#### Kết quả

- baseline test có thể chạy trước thay đổi.
- không còn secret production trong source.
- database reset và restore có script.
- container khởi động lặp lại không làm mất signing key.

#### Cổng nghiệm thu

- 100% existing integration suite pass.
- không còn password bootstrap trong source image.
- restore database thành công.
- backend startup không mất signing key.

### Giai đoạn 1: hoàn thiện credential lifecycle

Mục tiêu:

- quản lý credential tập trung;
- bỏ lộ trình UI khó hiểu;
- thu hồi credential an toàn.

#### Công việc

1. Mở rộng bảng `credential` hoặc schema WebAuthn để lưu:
   - credential label;
   - authenticator class;
   - transport;
   - AAGUID;
   - resident/discoverable;
   - backup eligible/state;
   - last used;
   - revoked at.
2. Tạo API list credential của chính người dùng.
3. Tạo API rename credential.
4. Tạo API revoke credential.
5. Áp dụng last-authenticator-protection.
6. Áp dụng admin-MFA protection.
7. Thêm audit event cho mọi credential lifecycle.

#### API mục tiêu

```text
GET    /api/v1/me/credentials
PATCH  /api/v1/me/credentials/{id}
DELETE /api/v1/me/credentials/{id}
```

#### Kết quả

- người dùng xem tất cả credential;
- người dùng đặt tên Passkey/USB key;
- revoke key mất.
- không thể xóa credential cuối cùng của admin.

#### Cổng nghiệm thu

- revoke một credential làm session/refresh liên quan hết hiệu lực theo policy.
- không thể revoke phương thức cuối cùng khi không còn backup.
- mọi thao tác tạo event audit.

#### Trạng thái triển khai

**Hoàn thành ngày 24/11/2026.**

- `GET /api/v1/me/credentials` chỉ trả dữ liệu không bí mật và bổ sung loại bộ xác thực, transport, AAGUID, resident-key và trạng thái backup.
- `PATCH /api/v1/me/credentials/{id}` cho phép đổi tên credential của chính người dùng; yêu cầu AAL2 gần đây và ghi audit.
- `DELETE /api/v1/me/credentials/{id}` giữ ownership check, AAL2, last-authenticator protection, audit và thu hồi các session/refresh token.
- Bổ sung audit theo từng credential cho đăng ký password/TOTP, thay TOTP, recovery revoke, WebAuthn và smart-card.
- WebAuthn transport được lưu từ registration record. `resident_key` nullable để không suy đoán cho credential cũ hoặc client chưa gửi thông tin `credProps`; có thể được điền ở Giai đoạn 2 từ dữ liệu client-reported, chỉ dùng làm thông tin hiển thị.
- UI “Bảo mật của tôi” hiển thị metadata và hỗ trợ đổi tên/thu hồi credential.
- Backend: 306 integration checks, 56 exception checks và 13 SMTP configuration checks đều pass; frontend: 7 test pass và production build pass.

### Giai đoạn 2: UI và MFA Passkey/WebAuthn

Mục tiêu:

- kích hoạt passkey hiện có backend;
- cho đăng ký và đăng nhập bằng passkey như second factor.

#### Công việc

1. Thêm nút `Thêm Passkey/Security Key` vào `Bảo mật của tôi`.
2. Gọi registration options bằng Bearer token.
3. Gọi `navigator.credentials.create`.
4. Chuyển buffer sang base64url.
5. Gửi attestationObject/clientDataJSON lên backend.
6. Hiển thị passkey mới.
7. Thêm nút `Đăng nhập bằng Passkey`.
8. Gọi authentication options theo username.
9. Gọi `navigator.credentials.get`.
10. Gửi credential ID, authenticatorData, clientDataJSON và signature.
11. Xử lý NotAllowedError, AbortError, InvalidStateError.
12. Thêm timeout và hướng dẫn USB/NFC.

#### Backend cần bổ sung

1. cho phép `-7` ES256 và `-8` EdDSA nếu policy chấp nhận;
2. lưu transport/AAGUID;
3. trả credential label;
4. chuẩn hóa error code;
5. kiểm tra UV trong registration/assertion;
6. giữ transaction claim one-time;
7. bind transaction tới user/session.

#### Luồng đăng ký

```mermaid
sequenceDiagram
    actor User
    participant UI
    participant API
    participant Browser
    participant Authenticator

    User->>UI: Thêm Passkey
    UI->>API: Registration options
    API-->>UI: Challenge + RP ID
    UI->>Browser: navigator.credentials.create
    Browser->>Authenticator: USB/NFC/Platform
    Authenticator-->>Browser: Attestation + public key
    Browser-->>UI: WebAuthn response
    UI->>API: Verify registration
    API-->>UI: Credential ACTIVE
```

#### Luồng đăng nhập

```mermaid
sequenceDiagram
    actor User
    participant UI
    participant API
    participant Browser
    participant Authenticator

    User->>UI: Username + Đăng nhập bằng Passkey
    UI->>API: Authentication options
    API-->>UI: Challenge + allowCredentials
    UI->>Browser: navigator.credentials.get
    Browser->>Authenticator: USB/NFC/Platform
    Authenticator-->>Browser: Assertion
    Browser-->>UI: WebAuthn response
    UI->>API: Verify assertion
    API-->>UI: AAL2 session
```

#### Cổng nghiệm thu

- USB key đăng ký thành công trên Chrome/Edge Windows.
- USB key xác thực thành công và tạo AAL2.
- credential sai origin không hợp lệ.
- challenge bị dùng lại bị từ chối.
- credential bị revoke không dùng lại được.
- network/Nginx TLS không làm WebAuthn fail.

#### Trạng thái triển khai

**Đã triển khai UI và backend; nghiệm thu phần cứng/môi trường thật còn chờ.**

- Trang `Bảo mật của tôi` gọi registration options/verify, yêu cầu browser tạo Passkey, rồi tải lại danh sách credential.
- Màn hình đăng nhập có luồng username + Passkey, gọi authentication options/verify và nhận session `WEBAUTHN_UV` ở AAL2.
- Browser binary được chuyển đổi Base64URL; request dùng timeout 120 giây và thông báo riêng cho NotAllowedError, AbortError, InvalidStateError, SecurityError và NotSupportedError.
- Backend yêu cầu UV, dùng challenge một lần, bind registration vào account/session, lưu AAGUID, transports, authenticator attachment và credential label.
- Chỉ ES256 (`-7`) được quảng bá/kiểm chứng. EdDSA (`-8`) chưa bật vì verifier hiện chưa hỗ trợ kiểm chứng thuật toán đó.
- `transports`, `authenticatorAttachment` và `resident_key` là metadata client-reported để hiển thị, không được dùng làm bằng chứng hay policy bảo mật. Attestation tiếp tục là `none`.
- Backend: 311 integration checks, 56 exception checks và 13 SMTP configuration checks pass. Frontend: 13 tests và production build pass.
- Chưa có security key vật lý trong môi trường này; chưa nghiệm thu USB trên Chrome/Edge Windows, NFC trên thiết bị thật, hoặc truy cập qua Nginx/public TLS. Các cổng này vẫn cần chạy trước khi coi rollout phần cứng hoàn tất.

### Giai đoạn 3: USB và NFC security key

Mục tiêu:

- hỗ trợ USB/NFC authenticator có thể xác thực qua trình duyệt.
- không viết giao diện NFC cấp thấp trong backend.

#### Công việc

1. Xây device matrix:
   - Windows + Edge/Chrome;
   - macOS + Safari/Chrome;
   - Android + Chrome;
   - iOS + Safari;
   - Linux + Chromium.
2. Xác định key USB/NFC mẫu và firmware.
3. Test CTAP2 USB trên Chromium.
4. Test CTAP2 NFC trên mobile hỗ trợ.
5. Bổ sung thông báo nếu môi trường không hỗ trợ NFC.
6. Thêm fallback USB hoặc smartphone.
7. Ghi `transport=usb/nfc/internal/cable` nếu browser trả metadata.
8. Test PIN/UV; không nhận presence-only.
9. Test multi-credential trên cùng account.

#### Hành vi UI

- mô tả rõ device cần cắm hoặc chạm;
- xử lý timeout;
- hướng dẫn chạm token lại;
- không yêu cầu người dùng nhập PIN vào web app;
- PIN được nhập ở authenticator hoặc OS;
- luôn dùng UV required.

#### Cổng nghiệm thu

- USB key đăng ký và xác thực.
- NFC key đăng ký hoặc xác thực trên ít nhất một mobile browser hỗ trợ.
- browser không hỗ trợ NFC có fallback USB hoặc hướng dẫn rõ ràng.
- PIN/UV thất bại không tạo session.
- canceled ceremony không tạo session.

#### Trạng thái triển khai

**Đã bổ sung đường đăng ký external security key; nghiệm thu phần cứng còn chờ.**

- UI có lựa chọn riêng cho Security Key USB/NFC và đặt `authenticatorAttachment=cross-platform`; lựa chọn Passkey thông thường vẫn giữ nguyên.
- Registration và login tiếp tục yêu cầu user verification. PIN được nhập trong UI của authenticator/hệ điều hành, không trong ứng dụng.
- Browser-provided transport metadata được lưu và trả về trong `allowCredentials`, giúp trình duyệt chọn transport đã đăng ký. Ứng dụng không truy cập NFC hoặc điều khiển CTAP trực tiếp.
- Thông báo hướng dẫn fallback sang USB hoặc Passkey trên điện thoại khi NFC không khả dụng.
- Backend test xác nhận cùng tài khoản có thể đăng ký nhiều security key, các credential đều được quảng bá khi đăng nhập và credential thứ hai tạo session AAL2. Virtual authenticator không mô phỏng hay chứng minh tương thích với thiết bị vật lý.
- Kiểm tra mã: 317 integration checks và 56 exception checks phía backend pass; 14 frontend tests và production build pass.
- Chưa có thiết bị thật/browser matrix trong môi trường này; USB/NFC trên Windows, macOS, Android, iOS, Linux, nhập PIN/UV qua OS, hủy ceremony và Nginx/TLS thực tế vẫn là cổng nghiệm thu bắt buộc.

### Giai đoạn 4: Discoverable credential/passwordless

Mục tiêu:

- hỗ trợ passkey định danh không cần nhập username.

#### Công việc

1. Thêm migration lưu resident credential/userHandle.
2. Thêm registration options `residentKey=require/preferred`.
3. Thêm login options không gửi allowCredentials.
4. Dùng userHandle assertion để tìm account.
5. Tránh ambiguous account mapping.
6. Bật Condensation/conditional UI nếu frontend và browser hỗ trợ.
7. Giữ password/TOTP recovery fallback.
8. Giới hạn passwordless cho account đủ điều kiện.

#### Backend API mục tiêu

```text
POST /api/v1/auth/webauthn/discoverable/options
POST /api/v1/auth/webauthn/discoverable/verify
```

#### Cổng nghiệm thu

- passkey resident xác thực không nhập username.
- credential thuộc account sai không truy cập account khác.
- account locked/inactive không đăng nhập.
- userHandle không trùng account.
- passwordless chỉ tạo AAL2.

#### Trạng thái triển khai

**Đã triển khai click-based discoverable login và resident-key registration. Browser E2E/conditional mediation còn chờ.**

- `residentKey` mặc định `preferred`; giao diện có lựa chọn riêng yêu cầu `required`.
- Discoverable options trả challenge accountless, yêu cầu UV và không gửi `allowCredentials`.
- Verify map userHandle qua lookup có unique constraint, rồi yêu cầu credential thuộc đúng account và đang active; lỗi account/credential không hợp lệ trả chung `AUTHENTICATION_FAILED`.
- Tài khoản locked/inactive và assertion không có userHandle hoặc không có UV bị từ chối. Thành công tạo session AAL2.
- Người dùng vẫn có username + Passkey, password, email OTP và luồng khôi phục làm fallback.
- Kiểm tra mã: 341 integration checks, 56 exception checks và 13 SMTP checks phía backend pass; 15 frontend tests và production build pass.
- Chưa có browser E2E/conditional mediation hoặc nghiệm thu với authenticator vật lý. `resident_key` vẫn là metadata từ browser; quyết định account/credential được xác minh bằng handle mapping, credential ownership/status và chữ ký assertion.

### Giai đoạn 5: policy và credential assurance

Mục tiêu:

- phân biệt passkey platform, hardware key, USB/NFC.
- áp dụng policy theo vai trò.

#### Policy đề xuất

Policy role không tự bật mặc định; administrator cấu hình qua API sau khi bảo đảm tất cả thành viên đang hoạt động đã có credential phù hợp.

| Vai trò | Credential / assurance | Điều kiện triển khai |
|---|---|---|
| Super Admin | WebAuthn UV; có thể yêu cầu WebAuthn-only và từ chối backup-eligible credential | Cấu hình riêng theo role; chưa xác minh phần cứng |
| Quản trị viên | WebAuthn UV, TOTP/password theo role policy | Cấu hình riêng theo role; UV luôn bắt buộc với WebAuthn |
| Nhân viên | Passkey, TOTP, password | Mặc định giữ hành vi hiện tại; không áp policy nếu chưa cấu hình |
| Tài khoản lab | Các phương thức hiện có | Chỉ local profile; không suy ra đảm bảo từ môi trường lab |

#### Công việc

1. Lưu AAGUID, authenticator attachment và backup eligibility/state; backup flags chỉ được đánh dấu verified sau assertion hợp lệ.
2. Cho quản trị viên đọc/cập nhật policy theo role.
3. Có thể bắt buộc WebAuthn UV thay cho password, OTP hoặc smart-card/TOTP primary.
4. Có thể từ chối backup-eligible credential trên cả username-based và discoverable login.
5. Áp dụng WebAuthn step-up theo operation/permission.
6. Giữ các session đang hoạt động khi policy đổi; policy mới áp dụng cho lần đăng nhập kế tiếp và operation có step-up tương ứng.
7. Chưa bật hardware-only, enterprise attestation hoặc FIDO Metadata Service; cần quyết định riêng do ảnh hưởng quyền riêng tư và tương thích.

API quản trị:

```text
GET /api/v1/roles/{roleId}/webauthn-policy
PUT /api/v1/roles/{roleId}/webauthn-policy
```

`PUT` nhận `requireWebAuthn`, `allowBackupEligible` và `stepUpOperations` (permission code được thực thi). Policy chỉ được bật khi mọi account thuộc assignment còn hiệu lực có credential phù hợp; thêm thành viên hoặc kích hoạt lại role bị giới hạn cũng phải qua kiểm tra. Khi từ chối backup-eligible, cần có ít nhất một credential non-backup đã được xác nhận bằng assertion có chữ ký.

`attestationPolicy` hiện cố định là `NONE`, `hardwareVerified=false`. AAGUID, transport và authenticator attachment là metadata; không dùng chúng để khẳng định thiết bị vật lý hoặc USB/NFC. `backup_eligibility_verified_at` ghi nhận lần xác nhận BE/BS gần nhất sau assertion hợp lệ; cờ này được xác minh bởi chữ ký authenticator. Thu hồi credential cuối cùng đáp ứng policy bị từ chối để tránh khóa tài khoản.

#### Cổng nghiệm thu

- role policy có thể chặn password/TOTP-only và yêu cầu WebAuthn UV.
- policy từ chối backup-eligible assertion ở cả hai luồng WebAuthn khi `allowBackupEligible=false`.
- operation step-up yêu cầu session AAL2 mới với `amr=WEBAUTHN_UV`.
- policy không thu hồi session đang hoạt động; thay đổi policy không bypass qua role assignment hoặc thu hồi credential cuối cùng.
- chưa nghiệm thu hardware-only; cần verified attestation và AAGUID allowlist trước khi tuyên bố USB/NFC hardware assurance.

### Giai đoạn 6: production hardening

Mục tiêu:

- sẵn sàng vận hành production.

#### Công việc

1. Tên miền thật và DNS.
2. Certificate từ CA.
3. Cấu hình RP ID/origin theo domain.
4. Production SMTP.
5. Email delivery monitoring.
6. Secret manager.
7. Database backup định kỳ.
8. Signing key backup/rotation.
9. Centralized log.
10. Alert STEP_UP_FAILED, repeated MFA fail, refresh reuse.
11. Rate limit authentication/register.
12. Penetration test.
13. Recovery drill.
14. CSP/config kiểm tra.

#### Cổng nghiệm thu

- production login từ domain thật.
- WebAuthn hoạt động trên đúng origin.
- no debug secret trong response/log.
- backup restore < RTO target.
- MFA và token reuse alert hoạt động.
- security review không có critical finding.

## 5. Lộ trình ưu tiên

```text
P0: Baseline và production hardening nền tảng
P1: Credential management
P1: WebAuthn MFA UI + USB
P1: Test và security review
P2: NFC support
P2: Credential policy
P2: Discoverable credential/passwordless (code đã triển khai; browser rollout còn chờ)
P3: Enterprise attestation và MDS
P3: Advanced recovery và lifecycle automation
```

Thứ tự khuyến nghị:

1. Giai đoạn 0.
2. Giai đoạn 1.
3. Giai đoạn 2.
4. Giai đoạn 3.
5. Giai đoạn 5 hoặc 6 xen kẽ.
6. Giai đoạn 4 đã triển khai; chỉ rollout rộng sau browser E2E và kiểm chứng recovery.
7. Giai đoạn enterprise attestation cuối cùng.

Không bật discoverable/passwordless diện rộng trước khi browser E2E và recovery được nghiệm thu.

## 6. Task backlog

### D0 - setup và baseline

- [ ] D0.1 [P] Tạo integration test baseline cho account, activation, password, TOTP.
- [ ] D0.2 [P] Tạo Playwright baseline login/logout/role.
- [ ] D0.3 Đổi secret/bootstrap credentials khỏi Compose defaults.
- [ ] D0.4 Thêm `.env.example` cho production.
- [ ] D0.5 Bổ sung database backup script.
- [ ] D0.6 Bổ sung signing/encryption key backup.
- [ ] D0.7 Tách test profile khỏi production profile.

### D1 - credential management

- [ ] D1.1 Tạo Flyway migration cho credential metadata.
- [ ] D1.2 Bổ sung WebAuthn credential label.
- [ ] D1.3 Bổ sung credential transport/AAGUID.
- [ ] D1.4 Thêm `GET /api/v1/me/credentials`.
- [ ] D1.5 Thêm `PATCH /api/v1/me/credentials/{id}`.
- [ ] D1.6 Thêm `DELETE /api/v1/me/credentials/{id}`.
- [ ] D1.7 Bổ sung audit event revoke/rename.
- [ ] D1.8 Bổ sung last-authenticator guard.
- [ ] D1.9 Hiển thị credential trong frontend.

### D2 - WebAuthn registration/login

- [x] D2.1 Dọn/rebuild frontend WebAuthn helpers.
- [x] D2.2 Thêm base64url encode/decode.
- [x] D2.3 Thêm registration UI.
- [x] D2.4 Gọi registration options.
- [x] D2.5 Gọi `navigator.credentials.create`.
- [x] D2.6 Gọi registration verify.
- [x] D2.7 Thêm login bằng Passkey.
- [x] D2.8 Gọi authentication options.
- [x] D2.9 Gọi `navigator.credentials.get`.
- [x] D2.10 Gọi authentication verify.
- [x] D2.11 Xử lý browser error.
- [x] D2.12 Thêm timeout UI.

### D3 - USB/NFC

- [ ] D3.1 Tạo browser/device compatibility matrix.
- [ ] D3.2 Test USB key bằng Chrome/Edge.
- [ ] D3.3 Test NFC key bằng mobile browser hỗ trợ.
- [x] D3.4 Thêm fallback USB/Passkey trên điện thoại.
- [x] D3.5 Ghi transport metadata.
- [ ] D3.6 Test UV PIN.
- [ ] D3.7 Test canceled NFC/USB ceremony.
- [ ] D3.8 Viết runbook hỗ trợ người dùng.

### D4 - passwordless

- [x] D4.1 Bổ sung residentKey policy.
- [x] D4.2 Tạo discoverable authentication options.
- [x] D4.3 Tạo discoverable authentication verify.
- [x] D4.4 Map userHandle tới account bằng lookup unique.
- [ ] D4.5 Thêm conditional UI/mediation nếu hỗ trợ.
- [x] D4.6 Viết test account ambiguity, account state, UV và AAL2.
- [x] D4.7 Giữ password/TOTP/email OTP và account recovery fallback.

### D5 - policy

- [x] D5.1 Lưu authenticator attachment/AAGUID và xác minh backup flags sau assertion có chữ ký.
- [x] D5.2 Thêm WebAuthn policy entity và API cấu hình theo role.
- [ ] D5.3 Hardware-only policy cho admin (tạm hoãn theo quyết định; attestation `none` không chứng minh thiết bị phần cứng).
- [x] D5.4 Từ chối backup-eligible passkey khi policy role không cho phép.
- [x] D5.5 Chốt attestation hiện tại là `none`; enterprise attestation chưa bật.
- [ ] D5.6 FIDO Metadata Service/AAGUID allowlist (tạm hoãn cùng hardware verification).
- [x] D5.7 Kiểm thử policy theo role, backup flags, step-up, enrollment và session preservation.

### D6 - production

- [ ] D6.1 Cấu hình domain/CA.
- [ ] D6.2 Cấu hình SMTP thực.
- [ ] D6.3 Cấu hình secret.
- [ ] D6.4 Cấu hình backup.
- [ ] D6.5 Cấu hình monitoring.
- [ ] D6.6 Cấu hình alert.
- [ ] D6.7 Kịch bản recovery drill.
- [ ] D6.8 Security review.
- [ ] D6.9 Penetration test.
- [ ] D6.10 Go-live và rollback.

## 7. API contract cần bổ sung

### Credential list

```http
GET /api/v1/me/credentials
```

Response:

```json
{
  "data": [
    {
      "id": "uuid",
      "credentialType": "WEBAUTHN",
      "label": "YubiKey USB",
      "aaguid": "string",
      "transports": ["usb", "nfc"],
      "backupEligible": false,
      "backupState": false,
      "status": "ACTIVE",
      "lastUsedAt": "timestamp"
    }
  ]
}
```

### Rename

```http
PATCH /api/v1/me/credentials/{id}
Content-Type: application/json

{"label":"YubiKey văn phòng"}
```

### Revoke

```http
DELETE /api/v1/me/credentials/{id}
```

Yêu cầu:

- session trong tác vụ phải AAL2 gần đây;
- không thể revoke credential của account khác;
- không xóa audit record;
- credential status chuyển `REVOKED`;
- revoke session liên quan nếu policy yêu cầu.

## 8. Database migration đề xuất

Migration đầu tiên nên bổ sung metadata mà không thay đổi cấu trúc hiện có:

```sql
ALTER TABLE webauthn_credential
  ADD COLUMN label VARCHAR(128),
  ADD COLUMN transports TEXT,
  ADD COLUMN credential_device_type VARCHAR(32),
  ADD COLUMN resident BOOLEAN,
  ADD COLUMN revoked_at VARCHAR(40);

ALTER TABLE credential
  ADD COLUMN label VARCHAR(128);
```

Không bắt buộc chạy ngay. Mỗi migration cần:

- backward compatible;
- flyway checksum;
- test MySQL/H2;
- backup trước production.

## 9. Test strategy

### Unit test

- OTP/TOTP;
- credential policy;
- sign counter;
- transaction expiry;
- origin/RP ID;
- userHandle mapping;
- password complexity.

### Integration test

- registration options;
- registration verify;
- authentication options;
- authentication verify;
- credential revoke;
- step-up;
- refresh/revoke.

### Browser test

- Chrome/Edge USB;
- Android Chrome NFC;
- iOS Safari nếu device có;
- canceled ceremony;
- wrong origin;
- wrong RP ID;
- wrong credential;
- timeout.

### Security test

- replay challenge;
- reuse transaction;
- cross-account credential;
- sign counter regression;
- revoked credential;
- locked account;
- refresh reuse;
- privilege escalation.

### Acceptance target

- 0 critical authentication vulnerability;
- 0 private key leak;
- 99.9% registration/authentication success trong thiết bị hỗ trợ;
- challenge verification < 500 ms server-side;
- lỗi browser không tạo token;
- revoke propagation < 5 giây;
- audit event đầy đủ.

## 10. Release và rollback

Mỗi release:

1. backup database.
2. backup signing/encryption key.
3. chạy migration trên staging.
4. chạy smoke test.
5. deploy backend.
6. deploy web.
7. kiểm tra `/api/v1/status`.
8. kiểm tra WebAuthn registration.
9. kiểm tra role and step-up.
10. giữ release trước để rollback.

Rollback:

- giữ database migration backward-compatible;
- rollback web/backend image;
- không xoá credential mới;
- không revoke signing key đang dùng nếu chưa overlap;
- phục hồi database volume chỉ khi có backup và downtime được duyệt.

## 11. Rủi ro và quyết định cần ghi nhận

| Rủi ro | Ảnh hưởng | Xử lý |
|---|---|---|
| Browser không hỗ trợ NFC | Người dùng không dùng mobile NFC | USB hoặc cross-device fallback |
| Resident key capacity | Hết chỗ lưu credential | giới hạn/cleanup credential |
| Synced passkey | Assurance thấp hơn hardware | policy theo role |
| Lost security key | Mất đăng nhập | recovery code và second hardware key |
| Attestation inconsistency | Reject legitimate device | attestation policy đơn giản ban đầu |
| Wrong origin/RP ID | Credential không hoạt động | staging/prod config matrix |
| Database metadata mất | Không biết credential thuộc device nào | migration và backup |
| Security key clone | sign counter bất thường | warn, step-up và revoke |

Quyết định mặc định đề xuất:

- passkey MFA trước;
- WebAuthn UV required;
- attestation none;
- ES256 primary;
- USB/NFC sau UI MFA;
- admin hardware preferred, chưa bắt buộc ở phase đầu;
- discoverable credential sau credential management;
- FIDO attestation allowlist chỉ enterprise.

## 12. Definition of Done

Một giai đoạn chỉ hoàn thành khi:

- source được build trong Docker;
- unit/integration test pass;
- browser test nếu giai đoạn UI;
- migration có backup/rollback;
- API audit event đầy đủ;
- tài liệu cập nhật;
- no secret leak;
- release được kiểm tra staging trước production;
- người dùng có recovery fallback.

## 13. Giai đoạn đầu nên bắt đầu

Khuyến nghị thực thi ngay:

1. Giai đoạn 0: freeze baseline và secrets.
2. Giai đoạn 1: credential lifecycle.
3. Giai đoạn 2: hoàn thiện WebAuthn MFA trên Chrome/Edge với USB.
4. Giai đoạn 3: NFC pilot trên một mobile browser và một security key.
5. Giai đoạn 5: role policy và assurance cho backup/step-up; hardware policy chỉ sau khi có verified attestation.
6. Giai đoạn 4 đã có click-based passwordless; hoàn tất browser E2E/conditional UI trước rollout rộng.

Giai đoạn 1, 2, 4 và phần role-policy của Giai đoạn 5 đã có implementation; hardware verification/allowlist, Giai đoạn 3 physical device/browser validation, Giai đoạn 4 browser E2E/conditional UI và production hardening vẫn còn.
