# KMA Local Card Agent (v1.1)

Workstation Local Card Agent dành cho hệ thống xác thực tập trung **KMA Identity** (Lộ trình A — giao thức APDU RSA-2048 v1/v1.1). Không phụ thuộc thư viện ngoài, chạy trực tiếp bằng **JDK 21 LTS**.

## 1. Các tính năng bảo mật và kiến trúc đã tích hợp

- **Tách kênh tuyệt đối:** Chỉ bind `127.0.0.1` (tự động từ chối khởi chạy nếu cấu hình `0.0.0.0` hoặc IP ngoài loopback).
- **Chống trang web lạ gọi trộm:** Whitelist `Origin` rõ ràng (cấm `*`), kiểm tra `Host`, yêu cầu header `X-KMA-Bridge-Client` và trả `Access-Control-Allow-Private-Network: true` cho Chrome/Edge Private Network Access (PNA).
- **Bảo vệ PIN & Admin PUK:** PIN và PUK không bao giờ đi ra khỏi máy trạm, không ghi log, xóa trắng `byte[]`/`char[]` trong `finally`, không tự động retry khi sai (`63Cx`).
- **Tách tầng Transport (`CardTransport`):** Đổi mượt giữa `MOCK` (giả lập Applet v1.1 trong RAM), `SIMULATOR` (`jcsl.exe` TCP `127.0.0.1:9025`) và `PCSC` (đầu đọc NFC/SmartCard thật qua `javax.smartcardio`).

## 2. Cách build và chạy nhanh trên Windows

Yêu cầu: **JDK 21 LTS** (`javac` và `java` có trong `PATH`).

```powershell
.\build.ps1
.\run.ps1
```

## 3. Đặc tả HTTP API cục bộ (`http://127.0.0.1:18787`)

| Endpoint | Method | Header bắt buộc | Mô tả |
|---|---|---|---|
| `/health` | `GET` | Không | Kiểm tra Agent đang chạy, chế độ transport và trạng thái thẻ |
| `/card/login` | `POST` | `X-KMA-Bridge-Client` | Nhận username/PIN, xin challenge từ backend, ký tại agent và trả challenge ID/chữ ký |
| `/card/identity` | `GET` | `X-KMA-Bridge-Client`, `Authorization: Bearer ...` | Đọc `cardIdentifier` (32 hex), `publicKeySpki` (Base64 DER), `fingerprintSha256` |
| `/card/sign` | `POST` | `X-KMA-Bridge-Client`, `Authorization: Bearer ...` | Nhận `{ "payload": "<Base64>", "pin": "123456" }`, VERIFY PIN rồi ký `SHA256withRSA` |
| `/card/change-pin` | `POST` | `X-KMA-Bridge-Client`, `Authorization: Bearer ...` | Nhận `{ "currentPin": "...", "newPin": "..." }`, thực hiện `INS 40` rồi `INS 42` |
| `/card/reset` | `POST` | `X-KMA-Bridge-Client`, `Authorization: Bearer ...` | Nhận `{ "adminPuk": "...", "initialPin": "123456" }`, xóa profile cũ, sinh Card ID + khóa RSA-2048 mới |
| `/card/provision` | `POST` | `X-KMA-Bridge-Client`, `Authorization: Bearer ...` | Nhận `{ "adminPuk": "...", "userCode": "...", "fullName": "...", "orgUnit": "..." }`, ghi profile UTF-8 (tối đa 240B) |
| `/card/profile` | `GET` | `X-KMA-Bridge-Client`, `Authorization: Bearer ...` | Đọc metadata cơ bản của user đang lưu trên thẻ để hiển thị/đối chiếu |

`/health` không cần xác thực. `/card/login` chỉ cần custom client header vì đây
là luồng trước đăng nhập; các endpoint thẻ còn lại yêu cầu bearer token hợp lệ
và quyền truy cập thẻ từ backend. Origin `https://smartcart.local` được phép
trong `agent.properties`; ứng dụng gọi agent tại `http://127.0.0.1:18787`.
`run.ps1` nạp `smartcart.local.crt` vào trust store riêng của tiến trình Java
khi file chứng chỉ nằm cạnh script.

Với `frontend-bridge-client.js`, truyền access token bằng `authorizationProvider`
cho các thao tác thẻ sau đăng nhập:

```javascript
const cardAgent = new KmaCardAgentClient({
  backendBaseUrl: 'https://smartcart.local',
  authorizationProvider: () => getCurrentAccessToken(),
});
```

## 4. Hợp đồng APDU v1.1 mở rộng (CLA `80`, P1/P2 `00`)

| Thao tác | INS | Input | Kết quả |
|---|---|---|---|
| Xác minh Admin PUK | `44` | 8–16 ký tự ASCII (MOCK mặc định: `99999999`) | `9000` (hoặc `63Cx` / `6983`) |
| Reset & Re-key | `50` | PIN khởi tạo 6–12 chữ số (cần `INS 44` trước đó) | `9000` (sinh mới Card ID + RSA-2048) |
| Ghi Profile User | `52` | UTF-8 `userCode\|fullName\|orgUnit\|issuedAt` (<= 240B, cần `INS 44`) | `9000` |
| Đọc Profile User | `54` | Không (`Le=00`) | Chuỗi UTF-8 profile + `9000` |

## 5. Lệnh PowerShell kiểm thử nhanh Reset & Provision (chế độ `MOCK`)

```powershell
$headers = @{
    "X-KMA-Bridge-Client" = "kma-idp-web-v1"
    "Authorization" = "Bearer <access-token-with-cardManage-permission>"
}

# 1. Reset & sinh cặp khóa RSA-2048 mới (Admin PUK mặc định ở MOCK là 99999999)
$resetBody = @{ adminPuk = "99999999"; initialPin = "654321" } | ConvertTo-Json
Invoke-RestMethod -Uri "http://127.0.0.1:18787/card/reset" -Method Post -Headers $headers -ContentType "application/json" -Body $resetBody

# 2. Nạp thông tin user xuống thẻ
$provBody = @{ adminPuk = "99999999"; userCode = "AT190101"; fullName = "Nguyen Van A"; orgUnit = "ATTT" } | ConvertTo-Json
Invoke-RestMethod -Uri "http://127.0.0.1:18787/card/provision" -Method Post -Headers $headers -ContentType "application/json" -Body $provBody

# 3. Đọc lại profile từ thẻ để đối chiếu
Invoke-RestMethod -Uri "http://127.0.0.1:18787/card/profile" -Method Get -Headers $headers
```
