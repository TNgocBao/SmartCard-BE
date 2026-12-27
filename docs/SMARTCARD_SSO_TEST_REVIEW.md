# Kiểm tra SmartCard và SSO — 26/12/2026

## Kết quả đã xác minh

| Phần | Môi trường | Kết quả |
|---|---|---|
| Backend nghiệp vụ | Spring Security + H2 tách biệt | 383 bước đạt |
| Thẻ → xác thực → cookie SSO → code/PKCE → UserInfo → thu hồi thẻ | Spring Security + H2, chữ ký RSA từ fixture phần mềm | 146 bước SSO đạt; không phải đầu đọc hoặc Oracle thật |
| Agent/APDU | MOCK; điều phối Oracle dùng runtime thay thế | 1.096 ca đạt, ma trận quyền 500 ca đạt |
| Ảnh thẻ | MOCK | 85 ca đạt; Card ID và SHA-256 JPEG khớp giữa hai JVM |
| FE | Node/Vite | 250 test đạt, build đạt; gồm 5 ca hồi quy hiển thị phiên |
| RP demo | Node + HTTP fixture | 32 test đạt |
| Xử lý lỗi HTTP/SQL | MockMvc cô lập, không mở kết nối mạng | 65 bước đạt, gồm CHECK MySQL và không rò rỉ SQL |
| Applet | Java Card converter | Build CAP đạt; 0 lỗi, 1 cảnh báo thiếu export của phiên bản minor trước |
| MySQL thật | Docker công bố cổng 13306 | Kết nối thành công MySQL **8.4.13**, hostname container `35bc603db735`; Flyway chạy trên database test riêng |
| UI thật | Web Docker tại localhost:8787, admin đã hoàn tất MFA | Tổng quan, tài khoản, tìm kiếm rỗng/xóa tìm kiếm, chặn form tạo tài khoản trống, bảo mật, phiên và danh mục quyền tải được; không thay đổi tài khoản/quyền hiện có |

Không cộng các nhóm trên thành một số ca end-to-end. Chưa thể kết luận mọi luồng ổn định.

## Lỗi tìm được và thay đổi

- Nhiều tab đăng nhập RP dùng cookie state riêng, không ghi đè luồng nhau.
- JWKS mới chỉ thay cache sau khi hợp lệ.
- Khi mất phản hồi refresh, RP dừng dùng refresh token cũ và yêu cầu đăng nhập lại; tránh vô tình kích hoạt phát hiện reuse.
- Đăng xuất trung tâm chỉ xóa phiên RP khi callback xác nhận; IdP lỗi vẫn có thể thử lại.
- Serialize authorize theo phiên IdP, tránh tạo consent/session-client trùng khi có yêu cầu đồng thời.
- UI thật hiển thị bản ghi phiên ACTIVE đã quá `expires_at` là “Đang hoạt động”. Đã sửa cách trình bày thành “Hết hạn”, giữ nguyên trạng thái gốc ở BE, ưu tiên trạng thái thu hồi; dịch `amr` và phương thức xác thực thành lời. Có 5 ca hồi quy. Chưa triển khai bản sửa lên container đang chạy.
- MySQL thật phát hiện `security_policy` vi phạm CHECK trả **500**. Đã thêm ánh xạ riêng MySQL `HY000/3819` → **409 RESOURCE_CONFLICT**, giữ lỗi SQL không xác định ở 500, và thêm kiểm thử không rò rỉ nội dung SQL. Bộ xử lý lỗi đạt 65 bước. **Chưa xác nhận lượt chạy lại MySQL hoàn chỉnh sau bản sửa.**

## Phần chưa hoàn tất và nguyên nhân

- Docker Desktop đang chạy; phiên công cụ bị từ chối quyền Docker API. Đã sử dụng trực tiếp cổng MySQL 13306 để thực hiện kiểm thử thật, không thay bằng H2.
- Lượt chạy dài bị bộ duyệt tự động dừng vì phát hiện kết nối telemetry Visual Studio ngoài phạm vi MySQL/UI. JVM kiểm tra đã bổ sung giới hạn kết nối chỉ vào MySQL loopback; lượt chạy tiếp vẫn bị chặn. Không ghi nhận bộ MySQL là đạt.
- Đã dọn các database và tài khoản test của hai lượt bị ngắt (`kma_verify_4adcd359acc0`, `kma_verify_4f45e19ffc3c`); database ứng dụng không bị sửa bởi các bộ kiểm thử này.
- Oracle thật: script tạo simulator riêng trên **19025**, không dùng thẻ/cổng 9025 hiện tại. Khởi tạo tiến trình thất bại với lỗi Windows **Illegal System DLL Relocation**. Không ghi nhận kiểm thử Oracle là đạt; chưa có simulator test được tạo thành công.
- Người dùng đã hoàn tất MFA trên UI thật; đã tiếp tục kiểm tra bằng chính phiên đó. Không thu hồi phiên hiện tại và không sửa/xóa phương thức xác thực của người dùng.
- Bản Docker hiện tại chưa chứa SSO mới: menu thiếu “Ứng dụng SSO”/“Ứng dụng của tôi”, danh mục chỉ có 17 quyền và chưa có quyền SSO. Asset đang chạy `/assets/index-DvVy0Mju.js` khác bản source vừa build. BE `18080/.well-known/openid-configuration` trả 401; web `8787/.well-known/openid-configuration` trả HTML SPA (không phải JSON Discovery). RP cổng 3001 chưa chạy. Cần rebuild/deploy source trước khi test UI SSO mới.
- Trang thẻ báo đúng lỗi không kết nối Local Card Agent 18787 và khóa các nút đọc/nạp hồ sơ. Chưa thực hiện được thao tác thẻ trên UI khi Agent không sẵn sàng.
- Chưa kiểm tra lại luồng HTTP hai RP và refresh qua mốc 5 phút trên MySQL thật. `scripts/check-live.mjs` hiện dành cho fixture dùng một lần.

## Chạy lại

Để cập nhật stack ứng dụng và khởi động RP demo (không xóa volume MySQL), tại `D:\ATBM-SYSTEM\backend`:

```powershell
docker compose -f compose.yaml -f compose.override.yaml -f compose.sso-demo.yaml up -d --build
```

Sau đó đăng nhập lại IdP, đăng ký client `sso-demo` theo [README demo](../sso-demo/README.md), mở `http://localhost:3001`. Agent vẫn là tiến trình Windows riêng; Oracle cần hoạt động trước khi kiểm thử thẻ. Phiên công cụ hiện không có quyền Docker API nên chưa thực hiện được bước rebuild này.

Tại `D:\ATBM-SYSTEM\backend`, khi terminal có quyền Docker:

```powershell
.\test-docker-mysql.ps1
```

Script tạo project Compose tên ngẫu nhiên, MySQL 8.4 dùng tmpfs, hai schema `kma_verify_business`/`kma_verify_sso`, tài khoản chỉ có quyền kiểm tra, và container test Agent MOCK riêng. Không mount volume ứng dụng. Lưu log tại `target/mysql-verification`, dọn project test trong `finally`. Đây là backend/Agent checks; không tự kiểm thử UI hoặc Oracle thật.

Oracle trên Windows, sau khi xử lý lỗi DLL và build applet:

```powershell
.\SmartCard-FE\card-applet\build.ps1
.\test-oracle.ps1
```

Script chỉ dùng cổng 19025 và file mới trong `target/oracle-verification-<GUID>`; nếu cổng đã được dùng thì dừng. Các ca có reset, đổi PIN/PUK và ghi ảnh chỉ áp dụng cho thẻ test mới. Không dùng script để kiểm tra phá hủy trên thẻ đang sử dụng.

Hướng dẫn mô hình và sử dụng SSO: [SSO_IMPLEMENTATION.md](SSO_IMPLEMENTATION.md), [README demo](../sso-demo/README.md).

## Mô hình trọng tâm

1. Agent 18787 giao tiếp APDU với Oracle 9025 hoặc đầu đọc. PIN/PUK và khóa riêng của thẻ không gửi tới BE.
2. BE tạo challenge; thẻ ký sau khi xác minh PIN; BE kiểm tra chữ ký bằng public key đã gán cho tài khoản.
3. Khi xác thực hoàn tất theo chính sách MFA, IdP đặt cookie SSO HttpOnly; MySQL lưu hash phiên.
4. Ứng dụng 3001 chuyển người dùng đến IdP. Phiên SSO còn hợp lệ thì IdP trả code một lần.
5. Máy chủ ứng dụng đổi code + PKCE verifier, kiểm tra token/JWKS và gọi UserInfo. Trình duyệt chỉ giữ cookie phiên ứng dụng.
6. Thu hồi thẻ/khóa tài khoản/thu hồi phiên làm phiên IdP mất hiệu lực; UserInfo/refresh của ứng dụng bị từ chối. Đăng xuất riêng ứng dụng vẫn giữ phiên IdP; đăng xuất trung tâm kết thúc phiên IdP hiện tại.
