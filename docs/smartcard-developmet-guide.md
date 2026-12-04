# Hướng dẫn phát triển thẻ NFC SmartCard cho KMA Identity

## 1. Mục đích và phạm vi

Tài liệu này hướng dẫn phát triển, kiểm thử và tích hợp applet Java Card NFC vào KMA Identity. Tích hợp hiện tại là giao thức APDU RSA riêng của hệ thống; nó **không phải FIDO2/CTAP2 và không tự động trở thành WebAuthn chỉ vì thẻ giao tiếp qua NFC**.

Tên file giữ nguyên theo yêu cầu: `smartcard-developmet-guide.md`.

## 2. Kiến trúc hiện tại và lựa chọn tích hợp

### 2.1 Luồng SmartCard RSA đang có

Các thành phần đã tồn tại:

- Applet: [IdentityApplet.java](../SmartCard-FE/card-applet/src/kma/idp/card/IdentityApplet.java)
- Contract APDU: [SMART_CARD_PROTOCOL.md](../SmartCard-FE/docs/SMART_CARD_PROTOCOL.md)
- APDU client: [CardClient.java](../SmartCard-FE/src/main/java/vn/kma/desktop/card/CardClient.java)
- PC/SC transport: [PcscTransport.java](../SmartCard-FE/src/main/java/vn/kma/desktop/card/PcscTransport.java)
- HTTP web host/bridge: [WebApplication.java](../SmartCard-FE/src/main/java/vn/kma/desktop/WebApplication.java)
- Backend challenge/verify: [AuthService.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/service/AuthService.java)
- Session/profile after authentication: [SessionService.java](../SmartCard-BE/src/main/java/vn/kma/idp/session/service/SessionService.java)

Hệ thống hiện thực hiện challenge-response:

1. Bridge đọc Card ID và khóa công khai từ applet.
2. Browser gửi username và Card ID đến backend để xin challenge.
3. Bridge gửi PIN cho applet bằng APDU VERIFY, rồi yêu cầu applet ký bytes challenge.
4. Browser gửi challenge ID và chữ ký về backend.
5. Backend xác minh RSA, chỉ consume challenge một lần, rồi tiếp tục MFA/enrollment theo trạng thái tài khoản và policy.

MFA/TOTP được áp dụng sau bước xác thực SmartCard chính khi tài khoản/policy yêu cầu. Thành công của chữ ký thẻ không đồng nghĩa luôn nhận session ngay; khi có session, `SessionService` cung cấp profile, quyền và thao tác phiên, không xử lý APDU hay xác minh chữ ký thẻ.

### 2.2 NFC và PC/SC

Applet có thể chạy với đầu đọc NFC nếu đầu đọc/driver trình bày thẻ contactless tương thích với PC/SC và chuyển tiếp ISO 7816 APDU (thường là ISO-DEP/ISO 14443-4). Một đầu đọc chỉ đọc NDEF hoặc UID không đáp ứng contract này. Card ID của applet là 16 byte sinh khi cài applet, không phải UID phần cứng NFC.

`PCSC` là loại transport của phần mềm, không chứng minh thiết bị là NFC hoặc phần cứng đã được xác minh. Cần thử với đúng model đầu đọc, thẻ Java Card, driver, OS và Nginx/origin sẽ dùng khi triển khai.

### 2.3 Giới hạn quan trọng của triển khai Docker/Nginx hiện tại

`WebApplication` gọi PC/SC trên chính máy đang chạy Java bridge. Trong cấu hình container, bridge nằm trong container/máy chủ; nó không thể tự truy cập đầu đọc NFC cắm vào máy tính của người dùng từ xa. Nginx chỉ chuyển tiếp HTTP, không chuyển tiếp thiết bị USB/NFC. Route `/bridge/` trong [nginx-smartcart.conf](../deploy/nginx-smartcart.conf) vì vậy hiện trỏ tới bridge phía máy chủ, không phải bridge cục bộ trên mỗi máy người dùng. Bridge hiện kiểm tra Host/Origin nhưng không yêu cầu bearer authentication; không coi các kiểm tra này là xác thực người dùng hoặc cho phép an toàn việc dùng chung đầu đọc.

Không nên công khai một bridge dùng chung để nhiều người gửi PIN/thao tác lên một đầu đọc máy chủ. Để giữ giao thức RSA hiện tại, cần cài một bridge cục bộ đã được bảo vệ trên từng workstation và thiết kế lại origin, xác thực client, CORS/Private Network Access, CSRF, cập nhật phần mềm và quyền truy cập reader. Phương án ít tích hợp riêng hơn cho người dùng trình duyệt là security key FIDO2 NFC qua WebAuthn.

## 3. Contract APDU v1 cần tương thích

Applet trên Oracle simulator dùng AID `A0000000010404`, CLA nghiệp vụ `80`, P1/P2 `00`. MOCK giữ AID riêng trong simulator in-memory. Dữ liệu nhiều byte dùng byte order big-endian theo encoding RSA/X.509 thông thường.

| Thao tác | APDU/INS | Input | Response thành công |
|---|---|---|---|
| SELECT applet | `00 A4 04 00`, AID, Le | AID 8 byte | `9000` |
| Đọc Card ID | `80 10 00 00`, Le `10` | Không | 16 byte ID |
| Đọc RSA modulus | `80 20 00 00`, Le `00` | Không | 256 byte modulus |
| Đọc RSA exponent | `80 21 00 00`, Le `08` | Không | Exponent, thông thường `010001` |
| Xác minh PIN | `80 40 00 00`, Lc, PIN | ASCII 6–12 chữ số | `9000` |
| Ký challenge | `80 30 00 00`, Lc, payload | 32–100 byte | Chữ ký RSA 256 byte |
| Đổi PIN | `80 42 00 00`, Lc, PIN mới | PIN mới ASCII 6–12 chữ số; VERIFY trước đó | `9000` |

`Le=00` biểu diễn tối đa 256 byte trong short APDU. Một APDU client cần xử lý đúng response status word, không chỉ đọc phần data.

### 3.1 Thuật toán, encoding và payload chính xác

- Khóa hiện tại: RSA-2048, public exponent 65537.
- Chữ ký: `SHA256withRSA`, PKCS#1 v1.5; applet dùng `Signature.ALG_RSA_SHA_256_PKCS1`.
- Public key đăng ký với backend: SPKI DER, sau đó Base64 chuẩn.
- Chữ ký gửi backend: 256 raw bytes, sau đó Base64 chuẩn.
- Card ID gửi API: 16 bytes dưới dạng 32 ký tự hex viết hoa.
- Backend tạo payload là Base64 của `ASCII("KMA-IDP-SMARTCARD-AUTH-V1:") || nonce`, nonce ngẫu nhiên 32 byte. Prefix dài 26 byte nên payload sau khi Base64 decode là 58 byte. Frontend decode Base64 trước khi gọi `INS 30`; không ký chuỗi Base64.
- Challenge gắn với account/credential ở backend, hết hạn sau 60 giây và chỉ được tiêu thụ một lần.

Không thay đổi prefix, byte encoding, padding hoặc thứ tự ký nếu chưa nâng phiên bản contract và cập nhật cả applet, `CardClient` và backend. Một chữ ký RSA trên nonce bất kỳ không tương thích nếu bytes được ký không trùng chính xác.

### 3.2 Status word

Applet v1 dùng `9000` khi thành công; `63Cx` khi PIN sai (`x` là số lần thử còn lại); `6982` khi chưa VERIFY; `6983` khi PIN bị khóa; `6700` sai độ dài; `6A80` dữ liệu sai; `6A86` P1/P2 sai; `6D00` INS không hỗ trợ; `6E00` CLA không hỗ trợ. Client cần hiển thị lỗi an toàn và không tự động retry APDU VERIFY.

## 4. Đăng ký credential và luồng API

### Đăng ký/gán thẻ

1. Quản trị viên đăng nhập và có quyền quản lý credential của tài khoản đích.
2. Bridge đọc Card ID, SPKI public key và fingerprint SHA-256.
3. Người quản trị đối chiếu fingerprint với thẻ của đúng người nhận.
4. Frontend gọi `POST /api/v1/accounts/{id}/smart-cards` với `cardIdentifier`, `publicKeySpki`, `transport` (`PCSC` hoặc `SIMULATOR`).
5. Backend lưu credential `SMART_CARD`, liên kết public key, rồi kích hoạt tài khoản theo logic hiện tại.

Giao diện đọc lại thẻ và so sánh Card ID/public key trước khi gửi yêu cầu gán. Backend kiểm tra định dạng public key RSA, nhưng endpoint hiện tại **chưa yêu cầu proof-of-possession** từ private key tại thời điểm enrollment. Với phát hành production, nên bổ sung enrollment challenge dùng một lần và yêu cầu applet ký challenge trước khi bind credential. Không dùng fingerprint do người dùng tự nhập làm bằng chứng sở hữu khóa.

Production chỉ chấp nhận transport `PCSC` khi `app.allow-simulator` không bật; `SIMULATOR` dành cho môi trường dev/test. Không bật simulator trong production.

### Đăng nhập

- `POST /api/v1/auth/smart-card/challenge` nhận `{username, cardIdentifier}`, trả `{challengeId, payload, expiresAt, algorithm}`.
- Bridge nhận payload và PIN; chỉ bridge gửi PIN tới reader/applet.
- `POST /api/v1/auth/smart-card/verify` nhận `{challengeId, signature}`.
- Kết quả có thể là token session, `requiresMfa` hoặc `requiresEnrollment`. Client phải hoàn tất nhánh được trả về trước khi hiển thị tài khoản đã đăng nhập.
- Sau khi có session, frontend gọi `GET /api/v1/me` qua [SessionController.java](../SmartCard-BE/src/main/java/vn/kma/idp/session/controller/SessionController.java); session và quyền do backend quản lý, không lưu trong applet.

PIN không được đưa vào request backend `/api/v1/auth/*`, log, analytics hoặc telemetry. Không đưa PIN, private key hay APDU chứa PIN vào thông báo lỗi. Cần đảm bảo đường gọi `/bridge` là bridge trên chính workstation; nếu `/bridge` đi qua Nginx tới web host từ xa, PIN sẽ được gửi tới máy chủ bridge đó dù không đi vào backend Identity API. HTTPS tới một máy chủ từ xa không làm cho bridge từ xa trở thành bridge cục bộ.

## 5. Yêu cầu thiết kế applet

### 5.1 Khóa và định danh

- Tạo khóa RSA bên trong thẻ; private key không xuất khỏi applet.
- Card ID phải duy nhất, không dùng UID hoặc số serial có thể đọc công khai làm bằng chứng xác thực.
- Đảm bảo khóa và ID tồn tại qua reset, mất nguồn, cập nhật phần mềm và tháo/lắp thẻ.
- Không tự động xóa/cài lại applet trên thẻ đã phát hành; thao tác cài đặt hiện tại giữ nguyên identity khi applet đã tồn tại.
- Nếu đổi RSA-2048 sang 3072/4096, phải nâng `CardClient.identity()`: client hiện tại bắt buộc modulus đúng 256 bytes/2048 bit dù backend chấp nhận một số kích thước lớn hơn.

### 5.2 PIN và xác thực người dùng

Applet hiện tại đặt PIN lab mặc định `123456`, cho 5 lần thử và không có cơ chế mở khóa từ xa. Đây là cấu hình demo, không dùng cho phát hành thật. Quy trình sản xuất cần personalized PIN an toàn, đổi PIN bắt buộc, hướng dẫn recovery/replacement và chính sách khóa thẻ.

**Lưu ý cần khắc phục trước khi phát hành:** client hiện tại chỉ gửi PIN 6–12 chữ số, nhưng lệnh VERIFY trong applet chỉ kiểm tra độ dài, không kiểm tra từng byte là chữ số. Applet mới nên kiểm tra định dạng ngay trong applet ở cả VERIFY và CHANGE PIN, giới hạn số lần thử trong secure storage và không cho reset bộ đếm bằng cách deselect/reset.

Lệnh VERIFY v1 truyền PIN dạng rõ trong data field của APDU; không mặc định rằng NFC đã mã hóa dữ liệu. Trước khi dùng NFC thật, đánh giá khả năng nghe lén/relay và thiết kế secure messaging hoặc cơ chế xác thực PIN khác phù hợp khả năng chip. Không gửi PIN qua API backend.

### 5.3 Chữ ký và trạng thái

- Chỉ ký sau khi PIN được xác minh.
- Reset trạng thái PIN đã xác minh sau khi ký, đổi PIN, deselect và mọi lỗi phù hợp với chính sách.
- Kiểm tra giới hạn độ dài APDU trước khi copy vào buffer; xử lý incoming APDU phân mảnh/chaining đúng nền tảng Java Card.
- Không ký payload rỗng, quá ngắn, quá dài hoặc sai version/domain.
- Giữ nguyên các lệnh đọc public key/Card ID cần thiết; không có lệnh đọc/export private key.
- Mỗi challenge chỉ nên có một lần sử dụng phía backend; lỗi mạng sau khi ký không được khiến client tự gửi lại proof không rõ trạng thái.

## 6. Phát triển và tích hợp theo từng bước

1. **Chốt profile thiết bị:** model Java Card, Java Card API version, RSA-2048 support, bộ nhớ persistent/transient, reader PC/SC NFC, OS và driver.
2. **Giữ contract v1 cho prototype:** trước tiên triển khai AID/INS/CLA, key generation, ID, PIN, signature, status words đúng bảng ở trên.
3. **Tách dữ liệu test:** simulator dùng khóa/ID riêng, không dùng dữ liệu demo để phát hành; không trộn transport `SIMULATOR` với credential production.
4. **Cập nhật PC/SC client:** nếu contract thay đổi, cập nhật `CardClient`, APDU framing, `CardOperationException` mapping và document protocol cùng một phiên bản.
5. **Tích hợp API:** giữ PIN ở bridge; gán public key qua `POST /api/v1/accounts/{id}/smart-cards`; login qua challenge và verify API. Thiết kế proof-of-possession cho enrollment trước khi triển khai thực tế.
6. **Chọn mô hình client:** triển khai bridge cục bộ cho từng workstation với security review, hoặc chọn WebAuthn/FIDO2 NFC nếu mục tiêu là xác thực trực tiếp từ browser/mobile.
7. **Kiểm thử theo ma trận:** unit test applet/APDU; simulator; reader NFC thật; Java Card thật; browser/OS; backend integration; Nginx HTTPS; mất kết nối, tháo thẻ giữa chừng, timeout, sai PIN, PIN bị khóa, challenge hết hạn/dùng lại, credential revoke.
8. **Đánh giá phát hành:** review thuật toán, side-channel, secure messaging, lifecycle/key rotation, personalization, firmware/CAP signing, quy trình thu hồi và quy trình thay thẻ.

Không coi test giả lập APDU hay virtual authenticator là bằng chứng tương thích phần cứng. Nghiệm thu cần reader và card vật lý trên từng cấu hình mục tiêu.

## 7. Build applet đang có

Applet nguồn hiện có trong `SmartCard-FE/card-applet/`. Script [build.ps1](../SmartCard-FE/card-applet/build.ps1) biên dịch với Java Card API 3.2.0 và converter target 3.2.0; cần Java Card Tools/Simulator và PowerShell trên môi trường build.

Trên Windows, từ thư mục `SmartCard-FE`:

```powershell
.\card-applet\build.ps1
.\card-applet\install-simulator.ps1
```

Giá trị mặc định trong script trỏ tới `D:\SmartCard\tools` và `D:\SmartCard\simulator`; cấu hình `JC_HOME_TOOLS`, `JC_HOME_SIMULATOR`, `JAVA_HOME` theo máy build. Lệnh cài simulator chỉ phục vụ dev. Không cài CAP lab hoặc sử dụng PIN mặc định lên thẻ production.

Các lần build cần kiểm tra:

```powershell
.\build.ps1
npm test
npm run build
```

Ngoài build, chạy APDU contract/integration tests hiện có và kiểm thử phần cứng. Build thành công không chứng minh CAP cài được trên mọi chip hoặc NFC reader.

## 8. Hai lộ trình NFC cần phân biệt

### Lộ trình A — Giữ SmartCard RSA v1

Phù hợp nếu muốn tương thích với backend challenge/verify và applet hiện tại. Cần có PC/SC bridge trên chính máy có đầu đọc; nếu đây là browser client từ xa thì phải phát triển local agent an toàn và sửa cách gọi `/bridge`. Có thể giữ nguyên API login; nên bổ sung enrollment proof-of-possession, cải thiện PIN provisioning và bảo vệ PIN APDU trước khi production.

### Lộ trình B — Java Card làm FIDO2 authenticator

Phù hợp nếu muốn browser tự yêu cầu chạm security key NFC bằng WebAuthn. Applet/thiết bị phải triển khai giao thức FIDO authenticator/CTAP2 NFC tương thích browser/OS và tạo assertion/attestation WebAuthn chuẩn. Backend hiện có WebAuthn registration/authentication APIs, nhưng một applet chỉ hỗ trợ INS `10/20/21/30/40/42` **không** đáp ứng giao thức này. Không gửi chữ ký RSA riêng của SmartCard vào endpoint WebAuthn để giả làm assertion.

Hai lộ trình có thể cùng tồn tại nhưng phải dùng tên credential, quy trình đăng ký, policy, UI và kiểm thử khác nhau. Khuyến nghị đánh giá Lộ trình A nếu yêu cầu là tái sử dụng thẻ/app backend hiện hữu; chọn Lộ trình B nếu yêu cầu cốt lõi là NFC security key dùng trực tiếp trong browser/mobile.

## 9. Luồng tích hợp tham chiếu

<!-- mermaid-checked: every participant uses `participant Id as "Label"`, no \n in aliases/messages/notes, every alt/opt/loop closed by end, no `:` inside any alias -->
```mermaid
sequenceDiagram
    participant Browser as "KMA Identity Web"
    participant Bridge as "Workstation Card Bridge"
    participant Reader as "PC/SC NFC Reader"
    participant Applet as "Java Card Applet"
    participant Backend as "Identity Backend"

    Browser->>Bridge: Read card identity
    Bridge->>Reader: Transmit SELECT and GET ID and public key
    Reader->>Applet: ISO 7816 APDUs
    Applet-->>Reader: Card ID and RSA public key
    Reader-->>Bridge: APDU responses
    Bridge-->>Browser: Card ID and SPKI
    Browser->>Backend: POST smart-card challenge
    Backend-->>Browser: Challenge ID and Base64 payload
    Browser->>Bridge: Sign payload with PIN
    Bridge->>Reader: VERIFY PIN then SIGN payload
    Reader->>Applet: INS 40 then INS 30
    Applet-->>Reader: RSA signature
    Reader-->>Bridge: Signature bytes
    Bridge-->>Browser: Base64 signature
    Browser->>Backend: POST smart-card verify
    Backend->>Backend: Verify signature and consume challenge once
    Backend-->>Browser: MFA step-up or session tokens
```

## 10. Checklist nghiệm thu

- [ ] AID, INS, CLA, P1/P2, độ dài và status words khớp contract phiên bản.
- [ ] Khóa private được tạo/giữ trong thẻ; test xác nhận không có APDU export.
- [ ] Card ID duy nhất và ổn định qua reset/power cycle.
- [ ] Chữ ký applet được backend xác minh trên đúng bytes payload, không phải Base64 text.
- [ ] PIN sai giảm counter; đủ số lần thì khóa; không có retry tự động.
- [ ] PIN không đi vào backend, audit/log, browser persistent storage hoặc analytics.
- [ ] Enrollment xác nhận fingerprint và có proof-of-possession trước khi phát hành production.
- [ ] MFA, account lock, credential revoke và challenge reuse/expiry hoạt động như backend quy định.
- [ ] Nginx không bị hiểu nhầm là cầu nối thiết bị NFC từ workstation người dùng đến container.
- [ ] Phần cứng thật đã test trên đúng reader, card, OS, browser và hostname HTTPS được hỗ trợ.

## 11. Thành phần hiện có và phần cần hoàn thiện

| Thành phần | Hiện trạng trong source | Còn cần làm |
|---|---|---|
| Java Card applet | [IdentityApplet.java](../SmartCard-FE/card-applet/src/kma/idp/card/IdentityApplet.java) đã triển khai AID/INS v1, RSA-2048, Card ID, PIN, ký challenge và đổi PIN. Đã reset `OwnerPIN` sau khi ký, đổi PIN thành công và khi deselect; đã giới hạn payload ký 32–100 byte. | `INS 40` hiện chỉ kiểm tra độ dài, chưa kiểm tra mỗi byte là ASCII `0`–`9`. PIN `123456` là PIN lab; cần personalization an toàn và kiểm thử chip/reader thật. |
| Transport | `CardTransport` và [PcscTransport.java](../SmartCard-FE/src/main/java/vn/kma/desktop/card/PcscTransport.java) đã có. Cùng lớp transport hỗ trợ Oracle Simulator qua socket provider cục bộ cổng 9025 và reader vật lý qua PC/SC. | Không có class riêng tên `SimulatorTransport`; cấu hình và đóng gói local runtime cho từng OS/reader còn cần chuẩn hóa. |
| APDU protocol client | [CardClient.java](../SmartCard-FE/src/main/java/vn/kma/desktop/card/CardClient.java) đã SELECT AID, đọc ID/modulus/exponent, dựng SPKI/fingerprint, VERIFY PIN, ký, đổi PIN và ánh xạ status word. | Client hiện yêu cầu RSA-2048 đúng 256-byte modulus. Kiểm tra tương thích reader/thẻ thật và thêm test protocol trên thiết bị mục tiêu. |
| HTTP bridge | [WebApplication.java](../SmartCard-FE/src/main/java/vn/kma/desktop/WebApplication.java) đã có `/bridge/status`, `POST /bridge/card/read`, `/bridge/card/sign`, `/bridge/card/pin`, và proxy `/api/*` tới backend cố định. Hỗ trợ cấu hình backend HTTPS bằng `IDP_API_BASE_URL`; mặc định bind `127.0.0.1`. | Các route thật là `/bridge/card/*`, không phải các tên `/card/identity`, `/card/sign`, `/card/change-pin` trong đề xuất. Cần cài/chạy bridge trên từng client; không bind public/LAN. |
| React UI | [main.jsx](../SmartCard-FE/src/web/main.jsx) đã gọi bridge để đọc/ký thẻ và gọi API challenge/verify; màn hình quản trị đọc fingerprint và gán credential. | UI hiện gọi các URL tương đối cùng origin. Mô hình POC bên dưới giữ UI và bridge cùng chạy local để không cần đổi CORS hoặc gọi localhost từ một origin từ xa. |
| Backend | [AuthController.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/controller/AuthController.java), [AuthService.java](../SmartCard-BE/src/main/java/vn/kma/idp/auth/service/AuthService.java), [AccountController.java](../SmartCard-BE/src/main/java/vn/kma/idp/account/controller/AccountController.java) đã có enrollment, challenge và verify. Challenge 58 byte có TTL 60 giây, verify chữ ký RSA và consume một lần; MFA/session tiếp tục do backend quyết định. | Enrollment hiện lưu public key sau đối chiếu fingerprint ở UI nhưng chưa có proof-of-possession. Cần bổ sung PoP trước khi phát hành credential production. |
| Nginx/Docker | Compose và [nginx-smartcart.conf](../deploy/nginx-smartcart.conf) đã đưa backend sau Nginx; Nginx route `/api/` tới backend và `/bridge/` tới web bridge trên **máy chủ**. | `/bridge/` trên server không thể truy cập reader cắm vào client ở xa. POC phải gọi bridge local trên client và chỉ gọi backend qua HTTPS. |

`SessionService` không xử lý APDU; nó quản lý profile/quyền/session sau khi backend hoàn tất xác thực. Vì vậy không cần chuyển card reader hay PIN tới `SessionService`.

## 12. POC: client ở máy khác gọi backend trung tâm

### 12.1 Topology khuyến nghị

Cho POC RSA/APDU, chạy bản web host + bridge trên chính workstation có đầu đọc. Trình duyệt mở UI local; web host xử lý APDU local và proxy API qua HTTPS tới backend trung tâm:

```text
CLIENT WORKSTATION
Browser -> http://127.0.0.1:8787 (local React + WebApplication)
WebApplication -> local PC/SC -> local NFC reader -> Java Card
WebApplication -> HTTPS https://<idp-host> -> Nginx -> backend -> MySQL

CENTRAL SERVER
Nginx :443 -> backend :8080 (DB chỉ ở network server)
```

Trong mô hình này, `/bridge/card/*` được xử lý ở client, còn `/api/v1/*` được proxy từ client tới server. Trình duyệt không cần gọi cross-origin tới backend hoặc localhost bridge; không phải bật CORS cho backend. Thẻ, PIN và APDU không được gửi tới backend Identity API.

### 12.2 Cấu hình thử

Trên server:

1. Chạy database/backend bằng Docker Compose như hiện tại.
2. Với mạng LAN hiện tại, ánh xạ `smartcart.local` tới IP LAN của server (`192.168.119.146`) trong DNS/hosts trên từng client. Tin cậy certificate tự ký `/etc/nginx/ssl/smartcart.local.crt` trên các client; certificate này không hợp lệ khi truy cập trực tiếp bằng IP.
3. Virtual host HTTPS của Nginx chỉ cho phép loopback và subnet LAN `192.168.119.0/24`; HTTP chỉ chuyển hướng sang HTTPS. Nginx chuyển tiếp FE tới `127.0.0.1:8788` và BE tới `127.0.0.1:18080`. Không public trực tiếp cổng backend hoặc database.
4. Kiểm tra từ workstation: `GET https://<idp-host>/api/v1/health` trả `200`.

Trên mỗi workstation Windows có reader:

1. Cài driver PC/SC, JRE tương thích, applet/CAP đã phát hành cho môi trường test và build FE theo [README.md](../SmartCard-FE/README.md).
2. Chạy local FE/bridge với backend URL của server:

   ```powershell
   cd SmartCard-FE
   .\run.ps1 -ApiBaseUrl https://<idp-host>
   ```

3. Giữ `WEB_BIND_ADDRESS=127.0.0.1` (mặc định), rồi mở `http://127.0.0.1:8787`.
4. Chọn `PCSC` khi dùng đầu đọc/thẻ vật lý. Chỉ chọn `SIMULATOR` trên môi trường dev/test có simulator cục bộ ở cổng 9025 và backend cho phép simulator.

Không dùng `WEB_BIND_ADDRESS=0.0.0.0` trên workstation. Không dùng URL public của web UI làm bridge trong test này; URL đó trỏ đến reader trên server.

### 12.3 Kiểm thử theo lớp

| Bước | Thao tác | Kết quả mong đợi |
|---|---|---|
| Kết nối server | Từ workstation gọi `https://<idp-host>/api/v1/health`. | `200`, certificate hợp lệ, hostname phân giải tới Nginx. |
| Proxy API từ client | Chạy local FE, gọi `http://127.0.0.1:8787/api/v1/health`. | Web host proxy tới backend HTTPS và trả lại `200`. |
| Bridge local | Gọi `GET http://127.0.0.1:8787/bridge/status`, sau đó đọc card từ UI. | Bridge trả `UP`; reader cục bộ tìm thấy applet và hiển thị ID/fingerprint. |
| Enrollment | Đăng nhập quản trị ở local UI, đọc thẻ, đối chiếu fingerprint, gán vào tài khoản test. | API server lưu credential `PCSC`; không gửi private key hoặc PIN lên backend. |
| Đăng nhập | Từ local UI nhập username/PIN; thực hiện challenge, ký tại bridge local, verify ở backend. | Session được tạo hoặc UI tiếp tục đúng nhánh MFA/enrollment. |
| Chữ ký sai | Dùng chữ ký không hợp lệ trong test API cô lập. | Backend từ chối `401`; không có session. |
| Replay/expiry | Gửi lại proof đã dùng hoặc dùng challenge quá 60 giây. | Backend từ chối; challenge không tạo session lần thứ hai. |
| Sai PIN | Nhập PIN sai một lần trên card test. | Hiển thị số lần thử còn lại; không tự retry VERIFY. Không dùng card production để kiểm tra khóa PIN. |
| Tách client/server | Không gắn reader vào server, chỉ gắn vào workstation. Thử login qua local UI. | SmartCard vẫn hoạt động; chứng minh APDU được xử lý tại client. |
| Mất kết nối | Tạm ngắt kết nối server, thử đọc card rồi thử xin challenge. | Đọc card local có thể hoạt động; challenge/API báo lỗi kết nối rõ ràng, không cấp session. |

`SmartCard-FE/scripts/check_web_bridge.py` hiện chỉ kiểm tra web host với upstream cô lập, không cần DB/thẻ; script được viết theo giả định Windows (`java.exe`, classpath `;`). Nó không chứng minh kết nối từ máy khác, TLS thật, PC/SC hay NFC. Cần chạy POC trên hai máy/VM riêng và reader thật để nghiệm thu mạng/phần cứng.

## 13. Giới hạn và tiêu chí qua POC

- Đường đi từ client tới backend phải dùng HTTPS hostname có certificate tin cậy; không dùng IP tùy ý với certificate không khớp.
- Client FE/bridge proxy API bằng `IDP_API_BASE_URL`; API backend vẫn xác thực session/permission như cũ.
- Reader được phát hiện trên client, không phải trên host Docker/Nginx.
- PIN chỉ được gửi từ UI tới bridge loopback của cùng client và từ bridge tới applet; không được ghi log hoặc gửi trong body API backend.
- Test đúng một lượt login, MFA khi tài khoản yêu cầu, wrong-PIN, invalid-signature, replay/expiry và credential revoke.
- Không kết luận NFC production-ready nếu chưa kiểm tra reader/card vật lý, secure messaging/PIN confidentiality, enrollment PoP và quy trình khóa/thay thẻ.

POC end-to-end chưa được chạy từ Windows client trong phiên này. Hostname bạn cung cấp (`idp.kma.local`) không phân giải được từ môi trường workspace hiện tại; certificate cũng chưa được trust trên Windows client/JRE, và simulator/reader phía client không được kết nối vào phiên này. Cần cấu hình DNS/hosts, trust CA/certificate hợp lệ trên browser và JRE, rồi mới chạy các bước trên. Không bỏ qua lỗi TLS bằng chế độ insecure. Các bước ở trên là kế hoạch test, không phải kết quả nghiệm thu.
