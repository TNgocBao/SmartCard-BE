# Review Project: Cấu trúc và luồng đọc code KMA Identity

Phiên bản tài liệu: 24/11/2026

Tài liệu này giúp người phát triển định vị chức năng, theo dõi luồng request và thực hiện code review đúng phạm vi. Tài liệu mô tả code hiện có, không phải tài liệu thiết kế mục tiêu.

Tài liệu liên quan:

- [Phân tích hệ thống](./HE_THONG_IDP.md)
- [Kế hoạch phát triển](./develop-direct.md)
- [Checklist phân tích](./requirements-checklist.md)

## 1. Hai module chính

Workspace có hai ứng dụng Java/Maven riêng biệt và một frontend React:

```text
SmartCard-BE/
  - Spring Boot REST Identity Provider
  - MySQL/Flyway
  - JWT, password, TOTP, OTP, WebAuthn, smart card

SmartCard-FE/
  - React/Vite UI
  - Java web bridge
  - PC/SC và card simulator bridge

compose.yaml
  - Docker Compose orchestration
```

Không phải một monolith Maven đa module. [SmartCard-BE/pom.xml](../SmartCard-BE/pom.xml) và [SmartCard-FE/pom.xml](../SmartCard-FE/pom.xml) là hai project Maven độc lập.

## 2. Login và logout nằm ở package nào

### 2.1 Password, smart card, refresh và transaction login

Package:

- controller: `vn.kma.idp.auth.controller`
- service: `vn.kma.idp.auth.service`
- repository: `vn.kma.idp.auth.repository`
- DTO: `vn.kma.idp.auth.dto`

Điểm vào chính là [AuthController.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/controller/AuthController.java):

| Endpoint | Method | Chức năng | Service |
|---|---|---|---|
| `/api/v1/auth/password` | POST | Đăng nhập bằng password | `AuthService.passwordLogin` |
| `/api/v1/auth/smart-card/challenge` | POST | Tạo smart-card challenge | `AuthService.challenge` |
| `/api/v1/auth/smart-card/verify` | POST | Xác minh chữ ký thẻ | `AuthService.verify` |
| `/api/v1/auth/refresh` | POST | Refresh access token | `AuthService.refresh` |

Các endpoint này thuộc nhóm public auth trong [SecurityConfiguration.java](../SmartCard-BE/src/main/java/vn/kma/idp/security/SecurityConfiguration.java). Nginx không thêm logic auth; chỉ route.

Business logic password/smart-card nằm trong [AuthService.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/service/AuthService.java).

### 2.2 TOTP và Email OTP

TOTP:

- controller: `vn.kma.idp.auth.controller.MfaController`
- service: `vn.kma.idp.auth.service.MfaService`
- TOTP credential: `vn.kma.idp.credential.service.TotpService`

Email OTP:

- controller: `vn.kma.idp.auth.controller.OtpController`
- service: `vn.kma.idp.auth.service.OtpService`
- outbox: `vn.kma.idp.audit.service.OutboxService`

TOTP là MFA của password/smart-card/WebAuthn. Email OTP là một phương thức đăng nhập giao dịch; OTP được hash trong authentication transaction.

### 2.3 WebAuthn

Package:

- controller: `vn.kma.idp.credential.controller.WebAuthnController`
- service: `vn.kma.idp.credential.service.WebAuthnService`
- verifier: `vn.kma.idp.credential.service.WebAuthnVerifier`
- repository: `vn.kma.idp.credential.repository.WebAuthnStore`

Các endpoint:

```text
POST /api/v1/me/webauthn/registration/options
POST /api/v1/me/webauthn/registration/verify
POST /api/v1/auth/webauthn/options
POST /api/v1/auth/webauthn/verify
POST /api/v1/auth/webauthn/discoverable/options
POST /api/v1/auth/webauthn/discoverable/verify
```

Hai endpoint registration yêu cầu Bearer session. Các endpoint authentication là public ceremonies; discoverable login không gửi username/`allowCredentials` và ánh xạ userHandle qua lookup duy nhất trước khi xác minh credential.

Policy theo role nằm trong package `vn.kma.idp.policy`:

```text
GET /api/v1/roles/{roleId}/webauthn-policy
PUT /api/v1/roles/{roleId}/webauthn-policy
```

Chỉ `idp.manage` với AAL2 gần đây được đọc/cập nhật policy. `requireWebAuthn` chặn phương thức primary không phải WebAuthn; `allowBackupEligible=false` từ chối assertion có BE flag đã được xác minh; `stepUpOperations` yêu cầu AAL2 gần đây với `amr=WEBAUTHN_UV`. Policy áp dụng kết hợp theo hướng hạn chế hơn trên các role đang hoạt động. Việc cập nhật policy không thu hồi session hiện tại; role assignment và thu hồi credential được kiểm tra để tránh gán policy mà không có credential phù hợp hoặc mất credential cuối cùng.

Attestation hiện cố định `NONE`; API trả `hardwareVerified=false`. AAGUID, transport và attachment chỉ là metadata, không chứng minh authenticator vật lý. `backup_flags_verified_at` ghi lần xác nhận BE/BS gần nhất qua assertion hợp lệ; thông tin do đăng ký `none` cung cấp chưa được coi là bằng chứng.

### 2.4 Logout

Logout nằm ở:

- controller: `vn.kma.idp.session.controller.SessionController`
- service: `vn.kma.idp.session.service.SessionService`
- session repository: `vn.kma.idp.session.repository.SessionQueryRepository`
- revoke implementation: `vn.kma.idp.auth.service.AuthService.revokeSession`

Endpoint:

```text
POST /api/v1/logout
Authorization: Bearer <access-token>
```

Luồng logout:

1. `SessionGuard` xác minh access token và session.
2. `SessionController.logout` nhận `UserPrincipal`.
3. `SessionService.logout` gọi `revoke(user, user.sessionId())`.
4. `AuthService.revokeSession` revoke `idp_session` và refresh token.
5. Session hiện tại không thể dùng lại.

Đối tượng `UserPrincipal` chứa `accountId`, `sessionId` và permissions. Nó được tạo trong `SessionGuard` sau khi JWT được xác minh và quyền được nạp lại từ database.

## 3. Cấu trúc backend

Cấu trúc backend theo package:

```text
SmartCard-BE/src/main/java/vn/kma/idp/
├── account/
├── audit/
├── auth/
├── client/
├── credential/
├── identity/
├── management/
├── policy/
├── rbac/
├── security/
├── session/
├── shared/
└── system/
```

Mỗi domain dùng 4 nhóm khả dụng:

```text
domain/
├── controller/
├── dto/
├── entity/
├── repository/
└── service/
```

Không phải tất cả package đều có đủ 5 nhóm. Dự án áp dụng organizational package theo domain thay vì package kỹ thuật duy nhất.

## 4. Đường đi của một HTTP request

Đối với request được bảo vệ:

```mermaid
flowchart LR
    A[Nginx] --> B[Spring MVC Controller]
    B --> C[Service]
    C --> D[Repository or Database]
    D --> C
    C --> B
    B --> E[Problem Detail hoặc JSON]
    F[SessionGuard] --> B
    F --> G[JwtService]
    F --> H[AuthRepository]
```

Trình tự chi tiết:

1. Nginx route request.
2. Spring Security chạy `SecurityConfiguration`.
3. `SessionGuard` đọc Bearer token nếu request có token.
4. `JwtService.verify` kiểm tra structure, issuer, audience, algorithm, signature và expiry.
5. `AuthRepository.isSessionActive` kiểm tra session/account.
6. Database permission được nạp lại vào `UserPrincipal`.
7. Controller validate request bằng Jakarta Validation.
8. Service kiểm tra business rule và step-up.
9. Repository thực thi SQL/JPA.
10. `ErrorResponses` chuẩn hóa lỗi thành Problem Detail.

Không có ambient cookie auth. Frontend gửi bearer token tường minh.

## 5. Vai trò từng package

### 5.1 `account`

Chức năng:

- tạo account;
- lock/unlock;
- gửi activation invitation;
- kích hoạt;
- đặt password lần đầu;
- recovery;
- credential revoke ở cấp account;
- bootstrap account.

File cần đọc:

- [AccountController.java](../SmartCard-BE/src/main/java/vn/kma/idp/account/controller/AccountController.java)
- [AccountService.java](../SmartCard-BE/src/main/java/vn/kma/idp/account/service/AccountService.java)
- [RecoveryController.java](../SmartCard-BE/src/main/java/vn/kma/idp/account/controller/RecoveryController.java)
- [RecoveryService.java](../SmartCard-BE/src/main/java/vn/kma/idp/account/service/RecoveryService.java)
- [EnrollmentService.java](../SmartCard-BE/src/main/java/vn/kma/idp/account/service/EnrollmentService.java)

Luồng activation:

```text
POST /auth/activate
  -> RecoveryService.activate
  -> tạo ENROLLMENT transaction

POST /auth/enrollment/password/set
  -> EnrollmentService.setPassword
  -> hash BCrypt và lưu PASSWORD credential

POST /auth/enrollment/totp/setup
  -> TOTP setup

POST /auth/enrollment/totp/verify
  -> kích hoạt TOTP
  -> kích hoạt account
  -> tạo session
```

### 5.2 `auth`

Chức năng:

- password login;
- MFA TOTP;
- Email OTP;
- smart card challenge;
- refresh token;
- session creation;
- authentication transaction;
- authentication event.

File nền tảng:

- [AuthController.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/controller/AuthController.java)
- [AuthService.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/service/AuthService.java)
- [MfaService.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/service/MfaService.java)
- [OtpService.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/service/OtpService.java)
- [AuthenticationTransactions.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/service/AuthenticationTransactions.java)

Khi review login, bắt đầu từ `AuthController` rồi `AuthService` rồi `MfaService`, sau đó kiểm tra `AuthRepository`.

### 5.3 `credential`

Chức năng:

- TOTP credential;
- WebAuthn credential;
- smart card credential;
- credential self service: list, rename, revoke;
- revoke credential.

API tự quản lý credential:

```text
GET    /api/v1/me/credentials
PATCH  /api/v1/me/credentials/{id}  {"credentialName":"..."}
DELETE /api/v1/me/credentials/{id}
```

Ba endpoint chỉ thao tác trên credential thuộc tài khoản hiện tại. Rename/revoke yêu cầu AAL2 gần đây; revoke cũng ngăn thu hồi phương thức chính cuối cùng và kết thúc các session/refresh token. Danh sách không trả secret hoặc public key, nhưng có metadata phù hợp như transport, AAGUID, backup state và resident-key (có thể `null` nếu chưa được client cung cấp). Các thay đổi lifecycle được ghi vào audit log.

Luồng WebAuthn:

```text
WebAuthnController
  -> WebAuthnService
  -> AuthenticationTransactions
  -> WebAuthnVerifier
  -> WebAuthnStore
  -> AuthService.createSession
```

Luồng policy:

```text
RoleWebAuthnPolicyController
  -> RoleWebAuthnPolicyService
  -> RoleWebAuthnPolicyRepository / RoleWebAuthnPolicyQueryRepository
  -> MfaService, WebAuthnService, AccessService
```

Luồng TOTP:

```text
TotpController
  -> TotpService
  -> TotpStore
  -> TotpAlgorithm
```

Không nên review `WebAuthnService` mà không đọc `WebAuthnVerifier` vì phần xác minh cryptographic nằm ở verifier.

### 5.4 `session`

Chức năng:

- profile;
- own sessions;
- revoke own session;
- logout;
- refresh token family.

Logout nằm ở package này.

File nền tảng:

- [SessionController.java](../SmartCard-BE/src/main/java/vn/kma/idp/session/controller/SessionController.java)
- [SessionService.java](../SmartCard-BE/src/main/java/vn/kma/idp/session/service/SessionService.java)
- [SessionQueryRepository.java](../SmartCard-BE/src/main/java/vn/kma/idp/session/repository/SessionQueryRepository.java)

### 5.5 `rbac`

Chức năng:

- role;
- permission;
- role assignment;
- privilege escalation checks;
- system role protection.

Luồng review bắt đầu từ [RoleManagementController.java](../SmartCard-BE/src/main/java/vn/kma/idp/rbac/controller/RoleManagementController.java), sau đó [RoleManagementService.java](../SmartCard-BE/src/main/java/vn/kma/idp/rbac/service/RoleManagementService.java).

### 5.6 `security`

Chức năng xuyên suốt:

- JWT;
- bearer session guard;
- password encoder;
- `AAL2` step-up;
- permission lookup;
- signing key.
- rate limiting;
- request tracing;
- secret encryption.

Các file quan trọng:

- [SecurityConfiguration.java](../SmartCard-BE/src/main/java/vn/kma/idp/security/SecurityConfiguration.java)
- [SessionGuard.java](../SmartCard-BE/src/main/java/vn/kma/idp/security/SessionGuard.java)
- [JwtService.java](../SmartCard-BE/src/main/java/vn/kma/idp/security/JwtService.java)
- [AccessService.java](../SmartCard-BE/src/main/java/vn/kma/idp/security/AccessService.java)
- [UserPrincipal.java](../SmartCard-BE/src/main/java/vn/kma/idp/security/UserPrincipal.java)
- [SecretBox.java](../SmartCard-BE/src/main/java/vn/kma/idp/security/SecretBox.java)

### 5.7 `audit`

Chức năng:

- audit log;
- email outbox;
- local MailHog mailbox;
- SMTP adapter;
- retry worker.

Package này thường được review cùng account/recovery/credential để xác minh mọi action thay đổi state đều có audit.

### 5.8 `system`

Chức năng:

- health check;
- status.

File: [SystemController.java](../SmartCard-BE/src/main/java/vn/kma/idp/system/controller/SystemController.java)

Endpoint:

```text
GET /api/v1/health
GET /api/v1/status
```

### 5.9 `management`

Cung cấp generic resource browsing cho dữ liệu hệ thống.

Review theo module nghiệp vụ thay vì đọc toàn bộ resource repository. `management` không thay thế authorization ở domain controller.

## 6. Cấu trúc frontend

Frontend React chỉ có một file ứng dụng chính:

- [main.jsx](../SmartCard-FE/src/web/main.jsx): state, routing UI, login, modal, account, role, credential.
- [api.js](../SmartCard-FE/src/web/api.js): API transport, bearer token, refresh token, request validation.
- [errors.json](../SmartCard-FE/src/web/errors.json): map error code sang text.
- [styles.css](../SmartCard-FE/src/web/styles.css): giao diện.

Luồng login frontend:

```text
login(v)
  -> password: api.call('/api/v1/auth/password')
  -> card: read bridge -> challenge -> sign -> verify
  -> OTP: otp/request -> otp/verify

accept(result)
  -> requiresEnrollment: enrollment
  -> requiresMfa: mở dialog TOTP
  -> session: lưu access/refresh trong memory
  -> load /api/v1/me
```

Luồng logout frontend:

```text
logout()
  -> POST /api/v1/logout
  -> finally clear ApiClient token state
  -> reset UI state
```

`ApiClient` lưu access/refresh token trong bộ nhớ, không dùng localStorage/cookie.

Hạn chế cấu trúc:

- `main.jsx` đang chứa quá nhiều domain;
- UI account/role/credential/sessions đều nằm cùng file;
- dễ tạo god-component;
- nên tách từng screen thành components/hooks trong giai đoạn refactor.

## 7. Java web bridge

Package `vn.kma.desktop` không phải backend API chính.

Nó cung cấp:

- static React build;
- `/bridge/*` card endpoint;
- proxy `/api/*` đến backend;
- loopback host restrictions;
- CORS/Host/origin filtering;
- PC/SC integration.

File bắt đầu:

- [WebApplication.java](../SmartCard-FE/src/main/java/vn/kma/desktop/WebApplication.java)
- [IdpApi.java](../SmartCard-FE/src/main/java/vn/kma/desktop/api/IdpApi.java)
- [SmartCardAuthenticationService.java](../SmartCard-FE/src/main/java/vn/kma/desktop/service/SmartCardAuthenticationService.java)

Web bridge không thay thế backend security. Nó là local UI/proxy boundary.

## 8. Repository và data access

Backend kết hợp:

- JPA repositories cho entity CRUD;
- JDBC repositories/service với aggregate SQL;
- `Database` helper cho insert và transaction;
- Flyway migration trong `src/main/resources/db/migration`.

Ví dụ:

- JPA: `RoleRepository`;
- aggregate JDBC: `RoleManagementRepository`;
- raw SQL: `AuthorizationRepository`;
- migration: `V1`, `V2`, `V3`, `V4`.

Khi review data change:

1. kiểm tra migration;
2. kiểm tra transaction;
3. kiểm tra lock/row consistency;
4. kiểm tra audit;
5. kiểm tra revoke old session/token nếu cần.

## 9. Authentication và session review

### Access token

`JwtService.issue` tạo RS256 JWT có:

- `sub`;
- `sid`;
- `permissions`;
- `amr`;
- `acr`;
- `iss`;
- `aud`;
- `jti`;
- `exp`;
- `nbf`.

Expiry là 5 phút.

### Refresh token

Refresh token là opaque token:

- lưu hash;
- có family ID;
- rotation;
- reuse detection;
- revoke token family khi detect reuse.

### AAL

`AuthService.issueSession` đặt:

- `AAL2` cho `PASSWORD+TOTP`;
- `AAL2` cho `WEBAUTHN_UV`;
- `AAL1` cho các phương thức đơn lẻ.

`AccessService.recentAal2` kiểm tra session level và timestamp trong 300 giây.

Các thao tác nhạy cảm phải review:

- role create/update;
- permission update;
- role assignment;
- signing key prepare/rotate/revoke;
- credential change;
- MFA reset.

## 10. Error handling review

Các service dùng `ApiException(status, code)`.

Ví dụ:

```java
throw new ApiException(403, "STEP_UP_REQUIRED");
```

`Errors` và `ErrorResponses` chuyển exception thành Problem Detail.

Controller nên:

- validate input;
- gọi service;
- không chứa business rule phức tạp.

Filter nên:

- không rò rỉ exception detail;
- trả request ID;
- không ghi secret/password.

## 11. Test organization

Backend test:

- `BusinessFlowTest`: integration flow tổng hợp;
- `IntegrationChecks`: 295 checks;
- `ExceptionHandlerTest`: lỗi và Problem Detail;
- `SmtpConfigurationTest`: cấu hình SMTP;
- `RbacFlowChecks`: RBAC;
- `VirtualWebAuthnAuthenticator`: WebAuthn test.

Khi review một feature:

1. thêm `IntegrationChecks` case;
2. hoặc thêm test tập trung trong package test phù hợp;
3. chạy `mvn test`;
4. kiểm tra report trong `target/test-results.json`.

Frontend test:

- `tests/*.test.js`;
- API client unit tests;
- Node test runner.

## 12. Deployment structure

Docker Compose gồm:

- `database`;
- `mailhog`;
- `backend`;
- `web`.

Nginx chạy ngoài Compose:

- cổng 80 redirect HTTPS;
- cổng 443 proxy `/api`, `/oauth2`, `/bridge`, `/`.

Compose:

- backend bind loopback 8080;
- web bind loopback 8787;
- backend không expose HTTPS trực tiếp;
- MySQL không publish ra host.
- MailHog SMTP/UI chỉ bind loopback.

## 13. Quy trình review theo từng module

### Review account

Đọc:

1. `AccountController`;
2. `AccountService`;
3. `RecoveryController`;
4. `RecoveryService`;
5. `EnrollmentService`;
6. migration schema.

Kiểm tra:

- activation token hash;
- one-time consume;
- password policy;
- TOTP setup;
- account state;
- audit.

### Review login

Đọc:

1. `AuthController`;
2. `AuthService`;
3. `MfaService`;
4. `AuthRepository`;
5. `SessionGuard`;
6. `JwtService`.

Kiểm tra:

- failed login;
- account lock;
- MFA branch;
- session level;
- refresh rotation;
- token leakage.

### Review logout

Đọc:

1. `SessionController`;
2. `SessionService`;
3. `AuthService.revokeSession`;
4. `AuthRepository.revokeSession/revokeSessionTokens`.

Kiểm tra:

- ownership;
- revoke refresh;
- revoke session;
- audit;
- frontend clear token.

### Review role

Đọc:

1. `RoleManagementController`;
2. `RoleManagementService`;
3. `RoleManagementRepository`;
4. `AccessService`;
5. `AuthorizationRepository`.

Kiểm tra:

- permission requirement;
- recent AAL2;
- privilege escalation;
- system role protection;
- scope organization/application.

### Review WebAuthn

Đọc:

1. `WebAuthnController`;
2. `WebAuthnService`;
3. `WebAuthnVerifier`;
4. `WebAuthnStore`;
5. `AuthenticationTransactions`;
6. frontend WebAuthn integration.

Kiểm tra:

- origin/RP ID;
- challenge TTL;
- one-time transaction;
- UV;
- sign counter;
- credential owner;
- AAL2.

### Review smart card

Đọc:

1. `AuthService.challenge/verify`;
2. `AccountService.enroll`;
3. `SmartCardAuthenticationService`;
4. `PcscTransport`;
5. `CardClient`.

Kiểm tra:

- public key validation;
- challenge expiry;
- one-time consume;
- simulator disabled in prod;
- PIN handling.

## 14. Điểm cần ưu tiên refactor

Những điểm làm code khó review hiện tại:

1. `main.jsx` quá lớn; nên tách screens/components/hooks.
2. Một số service/repository dùng nhiều Map thay cho DTO/entity typed.
3. SQL aggregate nằm trong repository nhưng không có contract document hoàn chỉnh.
4. Controller/service compact một dòng làm code khó review.
5. Một số package có JPA và JDBC cùng thời điểm.
6. Error code spread ở nhiều service/frontend.
7. Không có OpenAPI contract tập trung.
8. Passkey đã có luồng đăng ký/đăng nhập trong UI; browser E2E và kiểm thử USB/NFC vật lý vẫn cần bổ sung.

Refactor đề xuất:

1. thêm OpenAPI;
2. tách frontend theo feature folder;
3. thay một số Map DTO bằng typed record;
4. chia transaction boundary rõ ràng;
5. tạo integration test theo domain thay vì một file 295 checks;
6. chuẩn hóa audit metadata;
7. thêm architecture rule test.

## 15. Đổi mới code an toàn

Khi thêm chức năng:

1. tạo DTO request/response trong cùng domain;
2. tạo service method;
3. tạo repository method;
4. thêm controller endpoint;
5. thêm authorization check;
6. thêm audit;
7. thêm integration test;
8. thêm frontend API/UX;
9. cập nhật tài liệu.

Với auth, thứ tự review bắt buộc:

```text
Controller
  -> DTO/Validation
  -> SessionGuard/JWT
  -> AccessService
  -> Service
  -> Transaction
  -> Repository
  -> Audit
  -> ErrorResponse
```

Không review auth chỉ ở controller. Phần session, cryptography, reuse và account lock thường nằm ở service/repository.
