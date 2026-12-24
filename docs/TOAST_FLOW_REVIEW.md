# Rà soát toast, flow và kiểm thử SmartCard

Ngày 24/12/2026. Phạm vi là source thực tế được Compose build tại `SmartCard-BE`, `SmartCard-FE` và Agent chạy riêng. Không sửa thư mục FE/BE trùng tên khác.

## Kết quả

| Hạng mục | Kết quả và giới hạn |
|---|---|
| Ma trận thẻ, một seed `20261224` | **1.096/1.096 đạt**, không cộng các lần chạy cũ |
| Toàn bộ kiểm thử FE | **240/240 đạt**, gồm 182 kiểm thử soát toast bổ sung và 58 kiểm thử có sẵn |
| Mã lỗi | 176 thông báo được rà soát; test đối chiếu 151 mã literal phát ra trong source FE/BE/Agent, không thiếu bản dịch |
| Toast thao tác | Rà 25 chỗ gọi `toast` trong UI, ngoài khai báo hàm; đối chiếu thông báo với thao tác đã await |
| Bộ kiểm tra bổ sung | PIN/PUK recovery, vòng đời thẻ, Oracle coordinator bằng runtime thay thế đạt; 500 ma trận quyền kho và 85 bước kiểm tra ảnh đạt |
| Snapshot ảnh | Ghi/đọc bằng hai JVM: Card ID và SHA-256 JPEG trùng nhau |
| Build | FE/Vite đạt; toàn bộ Java Agent và test biên dịch đạt |

Ma trận1.096 ca dùng **MOCK** qua `CardClient` thật. Bộ Oracle coordinator chạy chính lớp quản lý kho với runtime thay thế; không phải Oracle VM. Chưa kiểm chứng applet trên Oracle/chip trong lượt này; lỗi native DLL đã ghi trong báo cáo trước vẫn là giới hạn vận hành. Không bảo đảm “mọi case” phần cứng chỉ từ số lượng kiểm thử.

## Phân bố 1.096 testcase

| Nhóm | Số ca |
|---|---:|
| Hồ sơ UTF-8, vòng ghi/đọc, IV/ciphertext | 200 |
| Truyền dữ liệu APDU theo độ dài | 240 |
| Hồ sơ vượt giới hạn, giữ dữ liệu trước đó | 200 |
| Ký/xác minh RSA và từ chối dữ liệu bị thay đổi | 140 |
| Độ dài payload ký không hợp lệ | 100 |
| PIN sai định dạng | 100 |
| CLA APDU không hỗ trợ | 100 |
| Đồng thời, vòng đời, xóa mảng bí mật, lỗi transport, khóa PUK | 16 |

Chi tiết từng ca: [CARD_FLOW_REVIEW.md](CARD_FLOW_REVIEW.md). Log lượt chạy: `kma-card-agent/target/review-1000-run.log`.

## Sửa trong lượt này

- PIN bị khóa hướng dẫn phục hồi bằng PUK và giữ dữ liệu; PUK bị khóa yêu cầu ngừng thử, không hứa tự mở khóa.
- Trùng Card ID hướng dẫn kiểm tra kho; không hướng dẫn tạo lại ngay sau lỗi.
- Bỏ thông báo yêu cầu applet v1.1 đã cũ; thông báo rõ cần phiên bản phù hợp giao thức hiện tại.
- Thông báo cấp lại, credential, hồ sơ dùng lời dễ hiểu. Toast hoàn tất trong hộp xác nhận nêu đúng tên thao tác.
- Bổ sung bản dịch `UNSUPPORTED_MEDIA_TYPE`, `NOT_ACCEPTABLE`; fallback HTTP cụ thể cho405/406/413/415/500/502/503.
- Mã lỗi dịch vụ có nghĩa được ưu tiên trước tên exception trình duyệt, tránh timeout thẻ bị báo thành lỗi Passkey.
- Ẩn bộ đếm retry không hợp lệ; validation không hiện tên trường nội bộ khi thiếu nhãn; raw message/stack không dùng làm toast.
- Mất kết nối khi nạp ảnh hướng dẫn đọc lại trạng thái trước khi nạp lại. Cơ chế cảnh báo kết quả chưa xác định khi đổi khóa/reset vẫn giữ nguyên.
- Viết lại [SMART_CARD_FLOWS.md](SMART_CARD_FLOWS.md) thành bản hiện tại: kiến trúc, AES/RSA, xác thực, tạo/chuyển thẻ Oracle, nạp/đọc hồ sơ, PIN/PUK/cấp lại và bảng APDU. Bỏ phần mô tả lịch sử mâu thuẫn.
- Sửa bộ sinh `CARD_FLOW_REVIEW.md`: bỏ các nhận định đã sai như “đọc không cần PIN”, “applet chưa reset”, “MOCK mất dữ liệu khi dừng”, cùng các số test BE/FE ghi cứng từ lượt cũ.

## File thay đổi trong lượt này

- `SmartCard-FE/src/web/main.jsx`, `errors.json`, `errorMessages.js`.
- `SmartCard-FE/tests/toastAudit.test.js` — kiểm tra bản dịch xuyên source, formatter và các thông báo dễ gây hiểu nhầm.
- `kma-card-agent/src/test/java/vn/kma/agent/CardMatrixChecks.java` — chỉ sửa sinh báo cáo, giữ nguyên ma trận kiểm thử.
- `docs/SMART_CARD_FLOWS.md`, `CARD_FLOW_REVIEW.md`, `PIN_PUK_ORACLE_LIFECYCLE.md`, `TOAST_FLOW_REVIEW.md`.

## Chạy lại

Từ `D:\ATBM-SYSTEM\backend`:

```powershell
.\kma-card-agent\test.ps1 -Seeds 20261224
.\kma-card-agent\review.ps1
cd .\SmartCard-FE
npm test
npm run build
```

Lệnh đầu chạy một lượt1.096 ca cùng các kiểm tra hỗ trợ; lệnh thứ hai chạy bộ100 ca riêng về kho/HTTP/FE. Không cộng lặp các ca trùng giữa các báo cáo. Lượt này chưa triển khai Docker hoặc thay CAP/snapshot người dùng.
