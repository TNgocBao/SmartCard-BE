# Kiểm thử luồng thẻ SmartCard

Lần chạy 2026-12-04T14:58:29.838949700Z. Seed 20261203. Tổng 1096, thất bại 0.

Chạy CardClient và InMemorySimulatorTransport thật của agent. MOCK thực thi APDU trong RAM. Kết quả này xác minh mô hình phần mềm, chưa xác minh applet CAP trên chip hay Oracle Simulator.

## Dữ liệu và luồng

Hồ sơ dùng UTF-8 gồm userCode, fullName, orgUnit và issuedAt, phân tách bằng dấu gạch đứng. Agent chuẩn hóa khoảng trắng đầu/cuối, thay ký tự phân tách trong từng trường và giới hạn tổng 240 byte. PUK xác minh qua INS 44 trước INS 52. Hồ sơ được mã hóa AES-128 CBC với IV mới và padding PKCS#7 trước khi lưu. INS 54 giải mã và trả hồ sơ rõ qua APDU. Public key và Card ID được đọc qua INS 20/21 và 10.

Đăng nhập dùng challenge từ backend, VERIFY PIN qua INS 40 rồi ký SHA256withRSA qua INS 30. Backend xác minh bằng public key đã đăng ký và tiêu thụ challenge một lần. PIN không gửi lên backend. Reset trong MOCK cần PUK, xóa hồ sơ và đổi Card ID, RSA, AES, PIN. Sau reset phải đăng ký lại public key hoặc hoàn tất reprovision bằng proof-of-possession.

## Phạm vi đã kiểm chứng trong phiên

Backend có 381 kiểm tra H2, FE–BE có 23 kiểm tra hợp đồng, giao diện có 16 bài test và build Vite thành công. HTTP local đã chạy agent MOCK và backend H2 qua đăng ký thẻ, ghi/đọc hồ sơ, PIN sai, ký/xác minh, phát lại, phiên và lịch sử. Các nhóm này được chạy riêng, tổng ma trận dưới đây chỉ đếm test agent.

## Những phần còn mở

Applet đã build CAP nhưng máy thiếu chương trình thực thi Oracle Simulator. INS 50 reset có trong MOCK và chưa được applet triển khai. Đọc hồ sơ chưa yêu cầu PIN, APDU trả dữ liệu rõ. AES-CBC hiện chưa có MAC để xác thực ciphertext. PUK mặc định 99999999 chỉ dành cho lab. MOCK mất dữ liệu khi dừng tiến trình. Chưa kiểm chứng mất nguồn trên chip, độ bền bộ nhớ, NFC Reader, MySQL local hoặc bản phát hành Maven với JDK 25. Thử nghiệm dùng JDK 21 và các JAR cache hiện có.

## Ma trận trường hợp

| Mã | Nhóm | Đầu vào | Kết quả mong đợi | Thực tế |
|---|---|---|---|---|
| C0001 | UTF8 | profile 0 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0002 | UTF8 | profile 1 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0003 | UTF8 | profile 2 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0004 | UTF8 | profile 3 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0005 | UTF8 | profile 4 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0006 | UTF8 | profile 5 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0007 | UTF8 | profile 6 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0008 | UTF8 | profile 7 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0009 | UTF8 | profile 8 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0010 | UTF8 | profile 9 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0011 | UTF8 | profile 10 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0012 | UTF8 | profile 11 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0013 | UTF8 | profile 12 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0014 | UTF8 | profile 13 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0015 | UTF8 | profile 14 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0016 | UTF8 | profile 15 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0017 | UTF8 | profile 16 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0018 | UTF8 | profile 17 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0019 | UTF8 | profile 18 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0020 | UTF8 | profile 19 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0021 | UTF8 | profile 20 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0022 | UTF8 | profile 21 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0023 | UTF8 | profile 22 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0024 | UTF8 | profile 23 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0025 | UTF8 | profile 24 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0026 | UTF8 | profile 25 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0027 | UTF8 | profile 26 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0028 | UTF8 | profile 27 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0029 | UTF8 | profile 28 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0030 | UTF8 | profile 29 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0031 | UTF8 | profile 30 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0032 | UTF8 | profile 31 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0033 | UTF8 | profile 32 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0034 | UTF8 | profile 33 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0035 | UTF8 | profile 34 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0036 | UTF8 | profile 35 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0037 | UTF8 | profile 36 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0038 | UTF8 | profile 37 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0039 | UTF8 | profile 38 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0040 | UTF8 | profile 39 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0041 | UTF8 | profile 40 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0042 | UTF8 | profile 41 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0043 | UTF8 | profile 42 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0044 | UTF8 | profile 43 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0045 | UTF8 | profile 44 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0046 | UTF8 | profile 45 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0047 | UTF8 | profile 46 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0048 | UTF8 | profile 47 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0049 | UTF8 | profile 48 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0050 | UTF8 | profile 49 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0051 | UTF8 | profile 50 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0052 | UTF8 | profile 51 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0053 | UTF8 | profile 52 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0054 | UTF8 | profile 53 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0055 | UTF8 | profile 54 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0056 | UTF8 | profile 55 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0057 | UTF8 | profile 56 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0058 | UTF8 | profile 57 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0059 | UTF8 | profile 58 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0060 | UTF8 | profile 59 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0061 | UTF8 | profile 60 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0062 | UTF8 | profile 61 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0063 | UTF8 | profile 62 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0064 | UTF8 | profile 63 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0065 | UTF8 | profile 64 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0066 | UTF8 | profile 65 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0067 | UTF8 | profile 66 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0068 | UTF8 | profile 67 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0069 | UTF8 | profile 68 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0070 | UTF8 | profile 69 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0071 | UTF8 | profile 70 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0072 | UTF8 | profile 71 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0073 | UTF8 | profile 72 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0074 | UTF8 | profile 73 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0075 | UTF8 | profile 74 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0076 | UTF8 | profile 75 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0077 | UTF8 | profile 76 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0078 | UTF8 | profile 77 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0079 | UTF8 | profile 78 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0080 | UTF8 | profile 79 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0081 | UTF8 | profile 80 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0082 | UTF8 | profile 81 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0083 | UTF8 | profile 82 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0084 | UTF8 | profile 83 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0085 | UTF8 | profile 84 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0086 | UTF8 | profile 85 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0087 | UTF8 | profile 86 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0088 | UTF8 | profile 87 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0089 | UTF8 | profile 88 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0090 | UTF8 | profile 89 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0091 | UTF8 | profile 90 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0092 | UTF8 | profile 91 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0093 | UTF8 | profile 92 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0094 | UTF8 | profile 93 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0095 | UTF8 | profile 94 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0096 | UTF8 | profile 95 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0097 | UTF8 | profile 96 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0098 | UTF8 | profile 97 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0099 | UTF8 | profile 98 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0100 | UTF8 | profile 99 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0101 | UTF8 | profile 100 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0102 | UTF8 | profile 101 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0103 | UTF8 | profile 102 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0104 | UTF8 | profile 103 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0105 | UTF8 | profile 104 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0106 | UTF8 | profile 105 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0107 | UTF8 | profile 106 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0108 | UTF8 | profile 107 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0109 | UTF8 | profile 108 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0110 | UTF8 | profile 109 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0111 | UTF8 | profile 110 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0112 | UTF8 | profile 111 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0113 | UTF8 | profile 112 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0114 | UTF8 | profile 113 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0115 | UTF8 | profile 114 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0116 | UTF8 | profile 115 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0117 | UTF8 | profile 116 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0118 | UTF8 | profile 117 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0119 | UTF8 | profile 118 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0120 | UTF8 | profile 119 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0121 | UTF8 | profile 120 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0122 | UTF8 | profile 121 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0123 | UTF8 | profile 122 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0124 | UTF8 | profile 123 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0125 | UTF8 | profile 124 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0126 | UTF8 | profile 125 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0127 | UTF8 | profile 126 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0128 | UTF8 | profile 127 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0129 | UTF8 | profile 128 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0130 | UTF8 | profile 129 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0131 | UTF8 | profile 130 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0132 | UTF8 | profile 131 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0133 | UTF8 | profile 132 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0134 | UTF8 | profile 133 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0135 | UTF8 | profile 134 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0136 | UTF8 | profile 135 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0137 | UTF8 | profile 136 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0138 | UTF8 | profile 137 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0139 | UTF8 | profile 138 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0140 | UTF8 | profile 139 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0141 | UTF8 | profile 140 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0142 | UTF8 | profile 141 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0143 | UTF8 | profile 142 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0144 | UTF8 | profile 143 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0145 | UTF8 | profile 144 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0146 | UTF8 | profile 145 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0147 | UTF8 | profile 146 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0148 | UTF8 | profile 147 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0149 | UTF8 | profile 148 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0150 | UTF8 | profile 149 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0151 | UTF8 | profile 150 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0152 | UTF8 | profile 151 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0153 | UTF8 | profile 152 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0154 | UTF8 | profile 153 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0155 | UTF8 | profile 154 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0156 | UTF8 | profile 155 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0157 | UTF8 | profile 156 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0158 | UTF8 | profile 157 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0159 | UTF8 | profile 158 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0160 | UTF8 | profile 159 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0161 | UTF8 | profile 160 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0162 | UTF8 | profile 161 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0163 | UTF8 | profile 162 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0164 | UTF8 | profile 163 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0165 | UTF8 | profile 164 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0166 | UTF8 | profile 165 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0167 | UTF8 | profile 166 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0168 | UTF8 | profile 167 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0169 | UTF8 | profile 168 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0170 | UTF8 | profile 169 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0171 | UTF8 | profile 170 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0172 | UTF8 | profile 171 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0173 | UTF8 | profile 172 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0174 | UTF8 | profile 173 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0175 | UTF8 | profile 174 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0176 | UTF8 | profile 175 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0177 | UTF8 | profile 176 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0178 | UTF8 | profile 177 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0179 | UTF8 | profile 178 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0180 | UTF8 | profile 179 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0181 | UTF8 | profile 180 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0182 | UTF8 | profile 181 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0183 | UTF8 | profile 182 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0184 | UTF8 | profile 183 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0185 | UTF8 | profile 184 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0186 | UTF8 | profile 185 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0187 | UTF8 | profile 186 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0188 | UTF8 | profile 187 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0189 | UTF8 | profile 188 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0190 | UTF8 | profile 189 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0191 | UTF8 | profile 190 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0192 | UTF8 | profile 191 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0193 | UTF8 | profile 192 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0194 | UTF8 | profile 193 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0195 | UTF8 | profile 194 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0196 | UTF8 | profile 195 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0197 | UTF8 | profile 196 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0198 | UTF8 | profile 197 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0199 | UTF8 | profile 198 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0200 | UTF8 | profile 199 | trimmed Unicode round trip; AES storage; fresh IV | PASS |
| C0201 | APDU-DATA | raw bytes=1 | exact encrypted write/read | PASS |
| C0202 | APDU-DATA | raw bytes=2 | exact encrypted write/read | PASS |
| C0203 | APDU-DATA | raw bytes=3 | exact encrypted write/read | PASS |
| C0204 | APDU-DATA | raw bytes=4 | exact encrypted write/read | PASS |
| C0205 | APDU-DATA | raw bytes=5 | exact encrypted write/read | PASS |
| C0206 | APDU-DATA | raw bytes=6 | exact encrypted write/read | PASS |
| C0207 | APDU-DATA | raw bytes=7 | exact encrypted write/read | PASS |
| C0208 | APDU-DATA | raw bytes=8 | exact encrypted write/read | PASS |
| C0209 | APDU-DATA | raw bytes=9 | exact encrypted write/read | PASS |
| C0210 | APDU-DATA | raw bytes=10 | exact encrypted write/read | PASS |
| C0211 | APDU-DATA | raw bytes=11 | exact encrypted write/read | PASS |
| C0212 | APDU-DATA | raw bytes=12 | exact encrypted write/read | PASS |
| C0213 | APDU-DATA | raw bytes=13 | exact encrypted write/read | PASS |
| C0214 | APDU-DATA | raw bytes=14 | exact encrypted write/read | PASS |
| C0215 | APDU-DATA | raw bytes=15 | exact encrypted write/read | PASS |
| C0216 | APDU-DATA | raw bytes=16 | exact encrypted write/read | PASS |
| C0217 | APDU-DATA | raw bytes=17 | exact encrypted write/read | PASS |
| C0218 | APDU-DATA | raw bytes=18 | exact encrypted write/read | PASS |
| C0219 | APDU-DATA | raw bytes=19 | exact encrypted write/read | PASS |
| C0220 | APDU-DATA | raw bytes=20 | exact encrypted write/read | PASS |
| C0221 | APDU-DATA | raw bytes=21 | exact encrypted write/read | PASS |
| C0222 | APDU-DATA | raw bytes=22 | exact encrypted write/read | PASS |
| C0223 | APDU-DATA | raw bytes=23 | exact encrypted write/read | PASS |
| C0224 | APDU-DATA | raw bytes=24 | exact encrypted write/read | PASS |
| C0225 | APDU-DATA | raw bytes=25 | exact encrypted write/read | PASS |
| C0226 | APDU-DATA | raw bytes=26 | exact encrypted write/read | PASS |
| C0227 | APDU-DATA | raw bytes=27 | exact encrypted write/read | PASS |
| C0228 | APDU-DATA | raw bytes=28 | exact encrypted write/read | PASS |
| C0229 | APDU-DATA | raw bytes=29 | exact encrypted write/read | PASS |
| C0230 | APDU-DATA | raw bytes=30 | exact encrypted write/read | PASS |
| C0231 | APDU-DATA | raw bytes=31 | exact encrypted write/read | PASS |
| C0232 | APDU-DATA | raw bytes=32 | exact encrypted write/read | PASS |
| C0233 | APDU-DATA | raw bytes=33 | exact encrypted write/read | PASS |
| C0234 | APDU-DATA | raw bytes=34 | exact encrypted write/read | PASS |
| C0235 | APDU-DATA | raw bytes=35 | exact encrypted write/read | PASS |
| C0236 | APDU-DATA | raw bytes=36 | exact encrypted write/read | PASS |
| C0237 | APDU-DATA | raw bytes=37 | exact encrypted write/read | PASS |
| C0238 | APDU-DATA | raw bytes=38 | exact encrypted write/read | PASS |
| C0239 | APDU-DATA | raw bytes=39 | exact encrypted write/read | PASS |
| C0240 | APDU-DATA | raw bytes=40 | exact encrypted write/read | PASS |
| C0241 | APDU-DATA | raw bytes=41 | exact encrypted write/read | PASS |
| C0242 | APDU-DATA | raw bytes=42 | exact encrypted write/read | PASS |
| C0243 | APDU-DATA | raw bytes=43 | exact encrypted write/read | PASS |
| C0244 | APDU-DATA | raw bytes=44 | exact encrypted write/read | PASS |
| C0245 | APDU-DATA | raw bytes=45 | exact encrypted write/read | PASS |
| C0246 | APDU-DATA | raw bytes=46 | exact encrypted write/read | PASS |
| C0247 | APDU-DATA | raw bytes=47 | exact encrypted write/read | PASS |
| C0248 | APDU-DATA | raw bytes=48 | exact encrypted write/read | PASS |
| C0249 | APDU-DATA | raw bytes=49 | exact encrypted write/read | PASS |
| C0250 | APDU-DATA | raw bytes=50 | exact encrypted write/read | PASS |
| C0251 | APDU-DATA | raw bytes=51 | exact encrypted write/read | PASS |
| C0252 | APDU-DATA | raw bytes=52 | exact encrypted write/read | PASS |
| C0253 | APDU-DATA | raw bytes=53 | exact encrypted write/read | PASS |
| C0254 | APDU-DATA | raw bytes=54 | exact encrypted write/read | PASS |
| C0255 | APDU-DATA | raw bytes=55 | exact encrypted write/read | PASS |
| C0256 | APDU-DATA | raw bytes=56 | exact encrypted write/read | PASS |
| C0257 | APDU-DATA | raw bytes=57 | exact encrypted write/read | PASS |
| C0258 | APDU-DATA | raw bytes=58 | exact encrypted write/read | PASS |
| C0259 | APDU-DATA | raw bytes=59 | exact encrypted write/read | PASS |
| C0260 | APDU-DATA | raw bytes=60 | exact encrypted write/read | PASS |
| C0261 | APDU-DATA | raw bytes=61 | exact encrypted write/read | PASS |
| C0262 | APDU-DATA | raw bytes=62 | exact encrypted write/read | PASS |
| C0263 | APDU-DATA | raw bytes=63 | exact encrypted write/read | PASS |
| C0264 | APDU-DATA | raw bytes=64 | exact encrypted write/read | PASS |
| C0265 | APDU-DATA | raw bytes=65 | exact encrypted write/read | PASS |
| C0266 | APDU-DATA | raw bytes=66 | exact encrypted write/read | PASS |
| C0267 | APDU-DATA | raw bytes=67 | exact encrypted write/read | PASS |
| C0268 | APDU-DATA | raw bytes=68 | exact encrypted write/read | PASS |
| C0269 | APDU-DATA | raw bytes=69 | exact encrypted write/read | PASS |
| C0270 | APDU-DATA | raw bytes=70 | exact encrypted write/read | PASS |
| C0271 | APDU-DATA | raw bytes=71 | exact encrypted write/read | PASS |
| C0272 | APDU-DATA | raw bytes=72 | exact encrypted write/read | PASS |
| C0273 | APDU-DATA | raw bytes=73 | exact encrypted write/read | PASS |
| C0274 | APDU-DATA | raw bytes=74 | exact encrypted write/read | PASS |
| C0275 | APDU-DATA | raw bytes=75 | exact encrypted write/read | PASS |
| C0276 | APDU-DATA | raw bytes=76 | exact encrypted write/read | PASS |
| C0277 | APDU-DATA | raw bytes=77 | exact encrypted write/read | PASS |
| C0278 | APDU-DATA | raw bytes=78 | exact encrypted write/read | PASS |
| C0279 | APDU-DATA | raw bytes=79 | exact encrypted write/read | PASS |
| C0280 | APDU-DATA | raw bytes=80 | exact encrypted write/read | PASS |
| C0281 | APDU-DATA | raw bytes=81 | exact encrypted write/read | PASS |
| C0282 | APDU-DATA | raw bytes=82 | exact encrypted write/read | PASS |
| C0283 | APDU-DATA | raw bytes=83 | exact encrypted write/read | PASS |
| C0284 | APDU-DATA | raw bytes=84 | exact encrypted write/read | PASS |
| C0285 | APDU-DATA | raw bytes=85 | exact encrypted write/read | PASS |
| C0286 | APDU-DATA | raw bytes=86 | exact encrypted write/read | PASS |
| C0287 | APDU-DATA | raw bytes=87 | exact encrypted write/read | PASS |
| C0288 | APDU-DATA | raw bytes=88 | exact encrypted write/read | PASS |
| C0289 | APDU-DATA | raw bytes=89 | exact encrypted write/read | PASS |
| C0290 | APDU-DATA | raw bytes=90 | exact encrypted write/read | PASS |
| C0291 | APDU-DATA | raw bytes=91 | exact encrypted write/read | PASS |
| C0292 | APDU-DATA | raw bytes=92 | exact encrypted write/read | PASS |
| C0293 | APDU-DATA | raw bytes=93 | exact encrypted write/read | PASS |
| C0294 | APDU-DATA | raw bytes=94 | exact encrypted write/read | PASS |
| C0295 | APDU-DATA | raw bytes=95 | exact encrypted write/read | PASS |
| C0296 | APDU-DATA | raw bytes=96 | exact encrypted write/read | PASS |
| C0297 | APDU-DATA | raw bytes=97 | exact encrypted write/read | PASS |
| C0298 | APDU-DATA | raw bytes=98 | exact encrypted write/read | PASS |
| C0299 | APDU-DATA | raw bytes=99 | exact encrypted write/read | PASS |
| C0300 | APDU-DATA | raw bytes=100 | exact encrypted write/read | PASS |
| C0301 | APDU-DATA | raw bytes=101 | exact encrypted write/read | PASS |
| C0302 | APDU-DATA | raw bytes=102 | exact encrypted write/read | PASS |
| C0303 | APDU-DATA | raw bytes=103 | exact encrypted write/read | PASS |
| C0304 | APDU-DATA | raw bytes=104 | exact encrypted write/read | PASS |
| C0305 | APDU-DATA | raw bytes=105 | exact encrypted write/read | PASS |
| C0306 | APDU-DATA | raw bytes=106 | exact encrypted write/read | PASS |
| C0307 | APDU-DATA | raw bytes=107 | exact encrypted write/read | PASS |
| C0308 | APDU-DATA | raw bytes=108 | exact encrypted write/read | PASS |
| C0309 | APDU-DATA | raw bytes=109 | exact encrypted write/read | PASS |
| C0310 | APDU-DATA | raw bytes=110 | exact encrypted write/read | PASS |
| C0311 | APDU-DATA | raw bytes=111 | exact encrypted write/read | PASS |
| C0312 | APDU-DATA | raw bytes=112 | exact encrypted write/read | PASS |
| C0313 | APDU-DATA | raw bytes=113 | exact encrypted write/read | PASS |
| C0314 | APDU-DATA | raw bytes=114 | exact encrypted write/read | PASS |
| C0315 | APDU-DATA | raw bytes=115 | exact encrypted write/read | PASS |
| C0316 | APDU-DATA | raw bytes=116 | exact encrypted write/read | PASS |
| C0317 | APDU-DATA | raw bytes=117 | exact encrypted write/read | PASS |
| C0318 | APDU-DATA | raw bytes=118 | exact encrypted write/read | PASS |
| C0319 | APDU-DATA | raw bytes=119 | exact encrypted write/read | PASS |
| C0320 | APDU-DATA | raw bytes=120 | exact encrypted write/read | PASS |
| C0321 | APDU-DATA | raw bytes=121 | exact encrypted write/read | PASS |
| C0322 | APDU-DATA | raw bytes=122 | exact encrypted write/read | PASS |
| C0323 | APDU-DATA | raw bytes=123 | exact encrypted write/read | PASS |
| C0324 | APDU-DATA | raw bytes=124 | exact encrypted write/read | PASS |
| C0325 | APDU-DATA | raw bytes=125 | exact encrypted write/read | PASS |
| C0326 | APDU-DATA | raw bytes=126 | exact encrypted write/read | PASS |
| C0327 | APDU-DATA | raw bytes=127 | exact encrypted write/read | PASS |
| C0328 | APDU-DATA | raw bytes=128 | exact encrypted write/read | PASS |
| C0329 | APDU-DATA | raw bytes=129 | exact encrypted write/read | PASS |
| C0330 | APDU-DATA | raw bytes=130 | exact encrypted write/read | PASS |
| C0331 | APDU-DATA | raw bytes=131 | exact encrypted write/read | PASS |
| C0332 | APDU-DATA | raw bytes=132 | exact encrypted write/read | PASS |
| C0333 | APDU-DATA | raw bytes=133 | exact encrypted write/read | PASS |
| C0334 | APDU-DATA | raw bytes=134 | exact encrypted write/read | PASS |
| C0335 | APDU-DATA | raw bytes=135 | exact encrypted write/read | PASS |
| C0336 | APDU-DATA | raw bytes=136 | exact encrypted write/read | PASS |
| C0337 | APDU-DATA | raw bytes=137 | exact encrypted write/read | PASS |
| C0338 | APDU-DATA | raw bytes=138 | exact encrypted write/read | PASS |
| C0339 | APDU-DATA | raw bytes=139 | exact encrypted write/read | PASS |
| C0340 | APDU-DATA | raw bytes=140 | exact encrypted write/read | PASS |
| C0341 | APDU-DATA | raw bytes=141 | exact encrypted write/read | PASS |
| C0342 | APDU-DATA | raw bytes=142 | exact encrypted write/read | PASS |
| C0343 | APDU-DATA | raw bytes=143 | exact encrypted write/read | PASS |
| C0344 | APDU-DATA | raw bytes=144 | exact encrypted write/read | PASS |
| C0345 | APDU-DATA | raw bytes=145 | exact encrypted write/read | PASS |
| C0346 | APDU-DATA | raw bytes=146 | exact encrypted write/read | PASS |
| C0347 | APDU-DATA | raw bytes=147 | exact encrypted write/read | PASS |
| C0348 | APDU-DATA | raw bytes=148 | exact encrypted write/read | PASS |
| C0349 | APDU-DATA | raw bytes=149 | exact encrypted write/read | PASS |
| C0350 | APDU-DATA | raw bytes=150 | exact encrypted write/read | PASS |
| C0351 | APDU-DATA | raw bytes=151 | exact encrypted write/read | PASS |
| C0352 | APDU-DATA | raw bytes=152 | exact encrypted write/read | PASS |
| C0353 | APDU-DATA | raw bytes=153 | exact encrypted write/read | PASS |
| C0354 | APDU-DATA | raw bytes=154 | exact encrypted write/read | PASS |
| C0355 | APDU-DATA | raw bytes=155 | exact encrypted write/read | PASS |
| C0356 | APDU-DATA | raw bytes=156 | exact encrypted write/read | PASS |
| C0357 | APDU-DATA | raw bytes=157 | exact encrypted write/read | PASS |
| C0358 | APDU-DATA | raw bytes=158 | exact encrypted write/read | PASS |
| C0359 | APDU-DATA | raw bytes=159 | exact encrypted write/read | PASS |
| C0360 | APDU-DATA | raw bytes=160 | exact encrypted write/read | PASS |
| C0361 | APDU-DATA | raw bytes=161 | exact encrypted write/read | PASS |
| C0362 | APDU-DATA | raw bytes=162 | exact encrypted write/read | PASS |
| C0363 | APDU-DATA | raw bytes=163 | exact encrypted write/read | PASS |
| C0364 | APDU-DATA | raw bytes=164 | exact encrypted write/read | PASS |
| C0365 | APDU-DATA | raw bytes=165 | exact encrypted write/read | PASS |
| C0366 | APDU-DATA | raw bytes=166 | exact encrypted write/read | PASS |
| C0367 | APDU-DATA | raw bytes=167 | exact encrypted write/read | PASS |
| C0368 | APDU-DATA | raw bytes=168 | exact encrypted write/read | PASS |
| C0369 | APDU-DATA | raw bytes=169 | exact encrypted write/read | PASS |
| C0370 | APDU-DATA | raw bytes=170 | exact encrypted write/read | PASS |
| C0371 | APDU-DATA | raw bytes=171 | exact encrypted write/read | PASS |
| C0372 | APDU-DATA | raw bytes=172 | exact encrypted write/read | PASS |
| C0373 | APDU-DATA | raw bytes=173 | exact encrypted write/read | PASS |
| C0374 | APDU-DATA | raw bytes=174 | exact encrypted write/read | PASS |
| C0375 | APDU-DATA | raw bytes=175 | exact encrypted write/read | PASS |
| C0376 | APDU-DATA | raw bytes=176 | exact encrypted write/read | PASS |
| C0377 | APDU-DATA | raw bytes=177 | exact encrypted write/read | PASS |
| C0378 | APDU-DATA | raw bytes=178 | exact encrypted write/read | PASS |
| C0379 | APDU-DATA | raw bytes=179 | exact encrypted write/read | PASS |
| C0380 | APDU-DATA | raw bytes=180 | exact encrypted write/read | PASS |
| C0381 | APDU-DATA | raw bytes=181 | exact encrypted write/read | PASS |
| C0382 | APDU-DATA | raw bytes=182 | exact encrypted write/read | PASS |
| C0383 | APDU-DATA | raw bytes=183 | exact encrypted write/read | PASS |
| C0384 | APDU-DATA | raw bytes=184 | exact encrypted write/read | PASS |
| C0385 | APDU-DATA | raw bytes=185 | exact encrypted write/read | PASS |
| C0386 | APDU-DATA | raw bytes=186 | exact encrypted write/read | PASS |
| C0387 | APDU-DATA | raw bytes=187 | exact encrypted write/read | PASS |
| C0388 | APDU-DATA | raw bytes=188 | exact encrypted write/read | PASS |
| C0389 | APDU-DATA | raw bytes=189 | exact encrypted write/read | PASS |
| C0390 | APDU-DATA | raw bytes=190 | exact encrypted write/read | PASS |
| C0391 | APDU-DATA | raw bytes=191 | exact encrypted write/read | PASS |
| C0392 | APDU-DATA | raw bytes=192 | exact encrypted write/read | PASS |
| C0393 | APDU-DATA | raw bytes=193 | exact encrypted write/read | PASS |
| C0394 | APDU-DATA | raw bytes=194 | exact encrypted write/read | PASS |
| C0395 | APDU-DATA | raw bytes=195 | exact encrypted write/read | PASS |
| C0396 | APDU-DATA | raw bytes=196 | exact encrypted write/read | PASS |
| C0397 | APDU-DATA | raw bytes=197 | exact encrypted write/read | PASS |
| C0398 | APDU-DATA | raw bytes=198 | exact encrypted write/read | PASS |
| C0399 | APDU-DATA | raw bytes=199 | exact encrypted write/read | PASS |
| C0400 | APDU-DATA | raw bytes=200 | exact encrypted write/read | PASS |
| C0401 | APDU-DATA | raw bytes=201 | exact encrypted write/read | PASS |
| C0402 | APDU-DATA | raw bytes=202 | exact encrypted write/read | PASS |
| C0403 | APDU-DATA | raw bytes=203 | exact encrypted write/read | PASS |
| C0404 | APDU-DATA | raw bytes=204 | exact encrypted write/read | PASS |
| C0405 | APDU-DATA | raw bytes=205 | exact encrypted write/read | PASS |
| C0406 | APDU-DATA | raw bytes=206 | exact encrypted write/read | PASS |
| C0407 | APDU-DATA | raw bytes=207 | exact encrypted write/read | PASS |
| C0408 | APDU-DATA | raw bytes=208 | exact encrypted write/read | PASS |
| C0409 | APDU-DATA | raw bytes=209 | exact encrypted write/read | PASS |
| C0410 | APDU-DATA | raw bytes=210 | exact encrypted write/read | PASS |
| C0411 | APDU-DATA | raw bytes=211 | exact encrypted write/read | PASS |
| C0412 | APDU-DATA | raw bytes=212 | exact encrypted write/read | PASS |
| C0413 | APDU-DATA | raw bytes=213 | exact encrypted write/read | PASS |
| C0414 | APDU-DATA | raw bytes=214 | exact encrypted write/read | PASS |
| C0415 | APDU-DATA | raw bytes=215 | exact encrypted write/read | PASS |
| C0416 | APDU-DATA | raw bytes=216 | exact encrypted write/read | PASS |
| C0417 | APDU-DATA | raw bytes=217 | exact encrypted write/read | PASS |
| C0418 | APDU-DATA | raw bytes=218 | exact encrypted write/read | PASS |
| C0419 | APDU-DATA | raw bytes=219 | exact encrypted write/read | PASS |
| C0420 | APDU-DATA | raw bytes=220 | exact encrypted write/read | PASS |
| C0421 | APDU-DATA | raw bytes=221 | exact encrypted write/read | PASS |
| C0422 | APDU-DATA | raw bytes=222 | exact encrypted write/read | PASS |
| C0423 | APDU-DATA | raw bytes=223 | exact encrypted write/read | PASS |
| C0424 | APDU-DATA | raw bytes=224 | exact encrypted write/read | PASS |
| C0425 | APDU-DATA | raw bytes=225 | exact encrypted write/read | PASS |
| C0426 | APDU-DATA | raw bytes=226 | exact encrypted write/read | PASS |
| C0427 | APDU-DATA | raw bytes=227 | exact encrypted write/read | PASS |
| C0428 | APDU-DATA | raw bytes=228 | exact encrypted write/read | PASS |
| C0429 | APDU-DATA | raw bytes=229 | exact encrypted write/read | PASS |
| C0430 | APDU-DATA | raw bytes=230 | exact encrypted write/read | PASS |
| C0431 | APDU-DATA | raw bytes=231 | exact encrypted write/read | PASS |
| C0432 | APDU-DATA | raw bytes=232 | exact encrypted write/read | PASS |
| C0433 | APDU-DATA | raw bytes=233 | exact encrypted write/read | PASS |
| C0434 | APDU-DATA | raw bytes=234 | exact encrypted write/read | PASS |
| C0435 | APDU-DATA | raw bytes=235 | exact encrypted write/read | PASS |
| C0436 | APDU-DATA | raw bytes=236 | exact encrypted write/read | PASS |
| C0437 | APDU-DATA | raw bytes=237 | exact encrypted write/read | PASS |
| C0438 | APDU-DATA | raw bytes=238 | exact encrypted write/read | PASS |
| C0439 | APDU-DATA | raw bytes=239 | exact encrypted write/read | PASS |
| C0440 | APDU-DATA | raw bytes=240 | exact encrypted write/read | PASS |
| C0441 | OVERSIZE | name bytes=241 | reject and retain previous data | PASS |
| C0442 | OVERSIZE | name bytes=242 | reject and retain previous data | PASS |
| C0443 | OVERSIZE | name bytes=243 | reject and retain previous data | PASS |
| C0444 | OVERSIZE | name bytes=244 | reject and retain previous data | PASS |
| C0445 | OVERSIZE | name bytes=245 | reject and retain previous data | PASS |
| C0446 | OVERSIZE | name bytes=246 | reject and retain previous data | PASS |
| C0447 | OVERSIZE | name bytes=247 | reject and retain previous data | PASS |
| C0448 | OVERSIZE | name bytes=248 | reject and retain previous data | PASS |
| C0449 | OVERSIZE | name bytes=249 | reject and retain previous data | PASS |
| C0450 | OVERSIZE | name bytes=250 | reject and retain previous data | PASS |
| C0451 | OVERSIZE | name bytes=251 | reject and retain previous data | PASS |
| C0452 | OVERSIZE | name bytes=252 | reject and retain previous data | PASS |
| C0453 | OVERSIZE | name bytes=253 | reject and retain previous data | PASS |
| C0454 | OVERSIZE | name bytes=254 | reject and retain previous data | PASS |
| C0455 | OVERSIZE | name bytes=255 | reject and retain previous data | PASS |
| C0456 | OVERSIZE | name bytes=256 | reject and retain previous data | PASS |
| C0457 | OVERSIZE | name bytes=257 | reject and retain previous data | PASS |
| C0458 | OVERSIZE | name bytes=258 | reject and retain previous data | PASS |
| C0459 | OVERSIZE | name bytes=259 | reject and retain previous data | PASS |
| C0460 | OVERSIZE | name bytes=260 | reject and retain previous data | PASS |
| C0461 | OVERSIZE | name bytes=261 | reject and retain previous data | PASS |
| C0462 | OVERSIZE | name bytes=262 | reject and retain previous data | PASS |
| C0463 | OVERSIZE | name bytes=263 | reject and retain previous data | PASS |
| C0464 | OVERSIZE | name bytes=264 | reject and retain previous data | PASS |
| C0465 | OVERSIZE | name bytes=265 | reject and retain previous data | PASS |
| C0466 | OVERSIZE | name bytes=266 | reject and retain previous data | PASS |
| C0467 | OVERSIZE | name bytes=267 | reject and retain previous data | PASS |
| C0468 | OVERSIZE | name bytes=268 | reject and retain previous data | PASS |
| C0469 | OVERSIZE | name bytes=269 | reject and retain previous data | PASS |
| C0470 | OVERSIZE | name bytes=270 | reject and retain previous data | PASS |
| C0471 | OVERSIZE | name bytes=271 | reject and retain previous data | PASS |
| C0472 | OVERSIZE | name bytes=272 | reject and retain previous data | PASS |
| C0473 | OVERSIZE | name bytes=273 | reject and retain previous data | PASS |
| C0474 | OVERSIZE | name bytes=274 | reject and retain previous data | PASS |
| C0475 | OVERSIZE | name bytes=275 | reject and retain previous data | PASS |
| C0476 | OVERSIZE | name bytes=276 | reject and retain previous data | PASS |
| C0477 | OVERSIZE | name bytes=277 | reject and retain previous data | PASS |
| C0478 | OVERSIZE | name bytes=278 | reject and retain previous data | PASS |
| C0479 | OVERSIZE | name bytes=279 | reject and retain previous data | PASS |
| C0480 | OVERSIZE | name bytes=280 | reject and retain previous data | PASS |
| C0481 | OVERSIZE | name bytes=281 | reject and retain previous data | PASS |
| C0482 | OVERSIZE | name bytes=282 | reject and retain previous data | PASS |
| C0483 | OVERSIZE | name bytes=283 | reject and retain previous data | PASS |
| C0484 | OVERSIZE | name bytes=284 | reject and retain previous data | PASS |
| C0485 | OVERSIZE | name bytes=285 | reject and retain previous data | PASS |
| C0486 | OVERSIZE | name bytes=286 | reject and retain previous data | PASS |
| C0487 | OVERSIZE | name bytes=287 | reject and retain previous data | PASS |
| C0488 | OVERSIZE | name bytes=288 | reject and retain previous data | PASS |
| C0489 | OVERSIZE | name bytes=289 | reject and retain previous data | PASS |
| C0490 | OVERSIZE | name bytes=290 | reject and retain previous data | PASS |
| C0491 | OVERSIZE | name bytes=291 | reject and retain previous data | PASS |
| C0492 | OVERSIZE | name bytes=292 | reject and retain previous data | PASS |
| C0493 | OVERSIZE | name bytes=293 | reject and retain previous data | PASS |
| C0494 | OVERSIZE | name bytes=294 | reject and retain previous data | PASS |
| C0495 | OVERSIZE | name bytes=295 | reject and retain previous data | PASS |
| C0496 | OVERSIZE | name bytes=296 | reject and retain previous data | PASS |
| C0497 | OVERSIZE | name bytes=297 | reject and retain previous data | PASS |
| C0498 | OVERSIZE | name bytes=298 | reject and retain previous data | PASS |
| C0499 | OVERSIZE | name bytes=299 | reject and retain previous data | PASS |
| C0500 | OVERSIZE | name bytes=300 | reject and retain previous data | PASS |
| C0501 | OVERSIZE | name bytes=301 | reject and retain previous data | PASS |
| C0502 | OVERSIZE | name bytes=302 | reject and retain previous data | PASS |
| C0503 | OVERSIZE | name bytes=303 | reject and retain previous data | PASS |
| C0504 | OVERSIZE | name bytes=304 | reject and retain previous data | PASS |
| C0505 | OVERSIZE | name bytes=305 | reject and retain previous data | PASS |
| C0506 | OVERSIZE | name bytes=306 | reject and retain previous data | PASS |
| C0507 | OVERSIZE | name bytes=307 | reject and retain previous data | PASS |
| C0508 | OVERSIZE | name bytes=308 | reject and retain previous data | PASS |
| C0509 | OVERSIZE | name bytes=309 | reject and retain previous data | PASS |
| C0510 | OVERSIZE | name bytes=310 | reject and retain previous data | PASS |
| C0511 | OVERSIZE | name bytes=311 | reject and retain previous data | PASS |
| C0512 | OVERSIZE | name bytes=312 | reject and retain previous data | PASS |
| C0513 | OVERSIZE | name bytes=313 | reject and retain previous data | PASS |
| C0514 | OVERSIZE | name bytes=314 | reject and retain previous data | PASS |
| C0515 | OVERSIZE | name bytes=315 | reject and retain previous data | PASS |
| C0516 | OVERSIZE | name bytes=316 | reject and retain previous data | PASS |
| C0517 | OVERSIZE | name bytes=317 | reject and retain previous data | PASS |
| C0518 | OVERSIZE | name bytes=318 | reject and retain previous data | PASS |
| C0519 | OVERSIZE | name bytes=319 | reject and retain previous data | PASS |
| C0520 | OVERSIZE | name bytes=320 | reject and retain previous data | PASS |
| C0521 | OVERSIZE | name bytes=321 | reject and retain previous data | PASS |
| C0522 | OVERSIZE | name bytes=322 | reject and retain previous data | PASS |
| C0523 | OVERSIZE | name bytes=323 | reject and retain previous data | PASS |
| C0524 | OVERSIZE | name bytes=324 | reject and retain previous data | PASS |
| C0525 | OVERSIZE | name bytes=325 | reject and retain previous data | PASS |
| C0526 | OVERSIZE | name bytes=326 | reject and retain previous data | PASS |
| C0527 | OVERSIZE | name bytes=327 | reject and retain previous data | PASS |
| C0528 | OVERSIZE | name bytes=328 | reject and retain previous data | PASS |
| C0529 | OVERSIZE | name bytes=329 | reject and retain previous data | PASS |
| C0530 | OVERSIZE | name bytes=330 | reject and retain previous data | PASS |
| C0531 | OVERSIZE | name bytes=331 | reject and retain previous data | PASS |
| C0532 | OVERSIZE | name bytes=332 | reject and retain previous data | PASS |
| C0533 | OVERSIZE | name bytes=333 | reject and retain previous data | PASS |
| C0534 | OVERSIZE | name bytes=334 | reject and retain previous data | PASS |
| C0535 | OVERSIZE | name bytes=335 | reject and retain previous data | PASS |
| C0536 | OVERSIZE | name bytes=336 | reject and retain previous data | PASS |
| C0537 | OVERSIZE | name bytes=337 | reject and retain previous data | PASS |
| C0538 | OVERSIZE | name bytes=338 | reject and retain previous data | PASS |
| C0539 | OVERSIZE | name bytes=339 | reject and retain previous data | PASS |
| C0540 | OVERSIZE | name bytes=340 | reject and retain previous data | PASS |
| C0541 | OVERSIZE | name bytes=341 | reject and retain previous data | PASS |
| C0542 | OVERSIZE | name bytes=342 | reject and retain previous data | PASS |
| C0543 | OVERSIZE | name bytes=343 | reject and retain previous data | PASS |
| C0544 | OVERSIZE | name bytes=344 | reject and retain previous data | PASS |
| C0545 | OVERSIZE | name bytes=345 | reject and retain previous data | PASS |
| C0546 | OVERSIZE | name bytes=346 | reject and retain previous data | PASS |
| C0547 | OVERSIZE | name bytes=347 | reject and retain previous data | PASS |
| C0548 | OVERSIZE | name bytes=348 | reject and retain previous data | PASS |
| C0549 | OVERSIZE | name bytes=349 | reject and retain previous data | PASS |
| C0550 | OVERSIZE | name bytes=350 | reject and retain previous data | PASS |
| C0551 | OVERSIZE | name bytes=351 | reject and retain previous data | PASS |
| C0552 | OVERSIZE | name bytes=352 | reject and retain previous data | PASS |
| C0553 | OVERSIZE | name bytes=353 | reject and retain previous data | PASS |
| C0554 | OVERSIZE | name bytes=354 | reject and retain previous data | PASS |
| C0555 | OVERSIZE | name bytes=355 | reject and retain previous data | PASS |
| C0556 | OVERSIZE | name bytes=356 | reject and retain previous data | PASS |
| C0557 | OVERSIZE | name bytes=357 | reject and retain previous data | PASS |
| C0558 | OVERSIZE | name bytes=358 | reject and retain previous data | PASS |
| C0559 | OVERSIZE | name bytes=359 | reject and retain previous data | PASS |
| C0560 | OVERSIZE | name bytes=360 | reject and retain previous data | PASS |
| C0561 | OVERSIZE | name bytes=361 | reject and retain previous data | PASS |
| C0562 | OVERSIZE | name bytes=362 | reject and retain previous data | PASS |
| C0563 | OVERSIZE | name bytes=363 | reject and retain previous data | PASS |
| C0564 | OVERSIZE | name bytes=364 | reject and retain previous data | PASS |
| C0565 | OVERSIZE | name bytes=365 | reject and retain previous data | PASS |
| C0566 | OVERSIZE | name bytes=366 | reject and retain previous data | PASS |
| C0567 | OVERSIZE | name bytes=367 | reject and retain previous data | PASS |
| C0568 | OVERSIZE | name bytes=368 | reject and retain previous data | PASS |
| C0569 | OVERSIZE | name bytes=369 | reject and retain previous data | PASS |
| C0570 | OVERSIZE | name bytes=370 | reject and retain previous data | PASS |
| C0571 | OVERSIZE | name bytes=371 | reject and retain previous data | PASS |
| C0572 | OVERSIZE | name bytes=372 | reject and retain previous data | PASS |
| C0573 | OVERSIZE | name bytes=373 | reject and retain previous data | PASS |
| C0574 | OVERSIZE | name bytes=374 | reject and retain previous data | PASS |
| C0575 | OVERSIZE | name bytes=375 | reject and retain previous data | PASS |
| C0576 | OVERSIZE | name bytes=376 | reject and retain previous data | PASS |
| C0577 | OVERSIZE | name bytes=377 | reject and retain previous data | PASS |
| C0578 | OVERSIZE | name bytes=378 | reject and retain previous data | PASS |
| C0579 | OVERSIZE | name bytes=379 | reject and retain previous data | PASS |
| C0580 | OVERSIZE | name bytes=380 | reject and retain previous data | PASS |
| C0581 | OVERSIZE | name bytes=381 | reject and retain previous data | PASS |
| C0582 | OVERSIZE | name bytes=382 | reject and retain previous data | PASS |
| C0583 | OVERSIZE | name bytes=383 | reject and retain previous data | PASS |
| C0584 | OVERSIZE | name bytes=384 | reject and retain previous data | PASS |
| C0585 | OVERSIZE | name bytes=385 | reject and retain previous data | PASS |
| C0586 | OVERSIZE | name bytes=386 | reject and retain previous data | PASS |
| C0587 | OVERSIZE | name bytes=387 | reject and retain previous data | PASS |
| C0588 | OVERSIZE | name bytes=388 | reject and retain previous data | PASS |
| C0589 | OVERSIZE | name bytes=389 | reject and retain previous data | PASS |
| C0590 | OVERSIZE | name bytes=390 | reject and retain previous data | PASS |
| C0591 | OVERSIZE | name bytes=391 | reject and retain previous data | PASS |
| C0592 | OVERSIZE | name bytes=392 | reject and retain previous data | PASS |
| C0593 | OVERSIZE | name bytes=393 | reject and retain previous data | PASS |
| C0594 | OVERSIZE | name bytes=394 | reject and retain previous data | PASS |
| C0595 | OVERSIZE | name bytes=395 | reject and retain previous data | PASS |
| C0596 | OVERSIZE | name bytes=396 | reject and retain previous data | PASS |
| C0597 | OVERSIZE | name bytes=397 | reject and retain previous data | PASS |
| C0598 | OVERSIZE | name bytes=398 | reject and retain previous data | PASS |
| C0599 | OVERSIZE | name bytes=399 | reject and retain previous data | PASS |
| C0600 | OVERSIZE | name bytes=400 | reject and retain previous data | PASS |
| C0601 | OVERSIZE | name bytes=401 | reject and retain previous data | PASS |
| C0602 | OVERSIZE | name bytes=402 | reject and retain previous data | PASS |
| C0603 | OVERSIZE | name bytes=403 | reject and retain previous data | PASS |
| C0604 | OVERSIZE | name bytes=404 | reject and retain previous data | PASS |
| C0605 | OVERSIZE | name bytes=405 | reject and retain previous data | PASS |
| C0606 | OVERSIZE | name bytes=406 | reject and retain previous data | PASS |
| C0607 | OVERSIZE | name bytes=407 | reject and retain previous data | PASS |
| C0608 | OVERSIZE | name bytes=408 | reject and retain previous data | PASS |
| C0609 | OVERSIZE | name bytes=409 | reject and retain previous data | PASS |
| C0610 | OVERSIZE | name bytes=410 | reject and retain previous data | PASS |
| C0611 | OVERSIZE | name bytes=411 | reject and retain previous data | PASS |
| C0612 | OVERSIZE | name bytes=412 | reject and retain previous data | PASS |
| C0613 | OVERSIZE | name bytes=413 | reject and retain previous data | PASS |
| C0614 | OVERSIZE | name bytes=414 | reject and retain previous data | PASS |
| C0615 | OVERSIZE | name bytes=415 | reject and retain previous data | PASS |
| C0616 | OVERSIZE | name bytes=416 | reject and retain previous data | PASS |
| C0617 | OVERSIZE | name bytes=417 | reject and retain previous data | PASS |
| C0618 | OVERSIZE | name bytes=418 | reject and retain previous data | PASS |
| C0619 | OVERSIZE | name bytes=419 | reject and retain previous data | PASS |
| C0620 | OVERSIZE | name bytes=420 | reject and retain previous data | PASS |
| C0621 | OVERSIZE | name bytes=421 | reject and retain previous data | PASS |
| C0622 | OVERSIZE | name bytes=422 | reject and retain previous data | PASS |
| C0623 | OVERSIZE | name bytes=423 | reject and retain previous data | PASS |
| C0624 | OVERSIZE | name bytes=424 | reject and retain previous data | PASS |
| C0625 | OVERSIZE | name bytes=425 | reject and retain previous data | PASS |
| C0626 | OVERSIZE | name bytes=426 | reject and retain previous data | PASS |
| C0627 | OVERSIZE | name bytes=427 | reject and retain previous data | PASS |
| C0628 | OVERSIZE | name bytes=428 | reject and retain previous data | PASS |
| C0629 | OVERSIZE | name bytes=429 | reject and retain previous data | PASS |
| C0630 | OVERSIZE | name bytes=430 | reject and retain previous data | PASS |
| C0631 | OVERSIZE | name bytes=431 | reject and retain previous data | PASS |
| C0632 | OVERSIZE | name bytes=432 | reject and retain previous data | PASS |
| C0633 | OVERSIZE | name bytes=433 | reject and retain previous data | PASS |
| C0634 | OVERSIZE | name bytes=434 | reject and retain previous data | PASS |
| C0635 | OVERSIZE | name bytes=435 | reject and retain previous data | PASS |
| C0636 | OVERSIZE | name bytes=436 | reject and retain previous data | PASS |
| C0637 | OVERSIZE | name bytes=437 | reject and retain previous data | PASS |
| C0638 | OVERSIZE | name bytes=438 | reject and retain previous data | PASS |
| C0639 | OVERSIZE | name bytes=439 | reject and retain previous data | PASS |
| C0640 | OVERSIZE | name bytes=440 | reject and retain previous data | PASS |
| C0641 | RSA | payload=32, variant=0 | valid signature; tamper rejected | PASS |
| C0642 | RSA | payload=33, variant=1 | valid signature; tamper rejected | PASS |
| C0643 | RSA | payload=34, variant=2 | valid signature; tamper rejected | PASS |
| C0644 | RSA | payload=35, variant=3 | valid signature; tamper rejected | PASS |
| C0645 | RSA | payload=36, variant=4 | valid signature; tamper rejected | PASS |
| C0646 | RSA | payload=37, variant=5 | valid signature; tamper rejected | PASS |
| C0647 | RSA | payload=38, variant=6 | valid signature; tamper rejected | PASS |
| C0648 | RSA | payload=39, variant=7 | valid signature; tamper rejected | PASS |
| C0649 | RSA | payload=40, variant=8 | valid signature; tamper rejected | PASS |
| C0650 | RSA | payload=41, variant=9 | valid signature; tamper rejected | PASS |
| C0651 | RSA | payload=42, variant=10 | valid signature; tamper rejected | PASS |
| C0652 | RSA | payload=43, variant=11 | valid signature; tamper rejected | PASS |
| C0653 | RSA | payload=44, variant=12 | valid signature; tamper rejected | PASS |
| C0654 | RSA | payload=45, variant=13 | valid signature; tamper rejected | PASS |
| C0655 | RSA | payload=46, variant=14 | valid signature; tamper rejected | PASS |
| C0656 | RSA | payload=47, variant=15 | valid signature; tamper rejected | PASS |
| C0657 | RSA | payload=48, variant=16 | valid signature; tamper rejected | PASS |
| C0658 | RSA | payload=49, variant=17 | valid signature; tamper rejected | PASS |
| C0659 | RSA | payload=50, variant=18 | valid signature; tamper rejected | PASS |
| C0660 | RSA | payload=51, variant=19 | valid signature; tamper rejected | PASS |
| C0661 | RSA | payload=52, variant=20 | valid signature; tamper rejected | PASS |
| C0662 | RSA | payload=53, variant=21 | valid signature; tamper rejected | PASS |
| C0663 | RSA | payload=54, variant=22 | valid signature; tamper rejected | PASS |
| C0664 | RSA | payload=55, variant=23 | valid signature; tamper rejected | PASS |
| C0665 | RSA | payload=56, variant=24 | valid signature; tamper rejected | PASS |
| C0666 | RSA | payload=57, variant=25 | valid signature; tamper rejected | PASS |
| C0667 | RSA | payload=58, variant=26 | valid signature; tamper rejected | PASS |
| C0668 | RSA | payload=59, variant=27 | valid signature; tamper rejected | PASS |
| C0669 | RSA | payload=60, variant=28 | valid signature; tamper rejected | PASS |
| C0670 | RSA | payload=61, variant=29 | valid signature; tamper rejected | PASS |
| C0671 | RSA | payload=62, variant=30 | valid signature; tamper rejected | PASS |
| C0672 | RSA | payload=63, variant=31 | valid signature; tamper rejected | PASS |
| C0673 | RSA | payload=64, variant=32 | valid signature; tamper rejected | PASS |
| C0674 | RSA | payload=65, variant=33 | valid signature; tamper rejected | PASS |
| C0675 | RSA | payload=66, variant=34 | valid signature; tamper rejected | PASS |
| C0676 | RSA | payload=67, variant=35 | valid signature; tamper rejected | PASS |
| C0677 | RSA | payload=68, variant=36 | valid signature; tamper rejected | PASS |
| C0678 | RSA | payload=69, variant=37 | valid signature; tamper rejected | PASS |
| C0679 | RSA | payload=70, variant=38 | valid signature; tamper rejected | PASS |
| C0680 | RSA | payload=71, variant=39 | valid signature; tamper rejected | PASS |
| C0681 | RSA | payload=72, variant=40 | valid signature; tamper rejected | PASS |
| C0682 | RSA | payload=73, variant=41 | valid signature; tamper rejected | PASS |
| C0683 | RSA | payload=74, variant=42 | valid signature; tamper rejected | PASS |
| C0684 | RSA | payload=75, variant=43 | valid signature; tamper rejected | PASS |
| C0685 | RSA | payload=76, variant=44 | valid signature; tamper rejected | PASS |
| C0686 | RSA | payload=77, variant=45 | valid signature; tamper rejected | PASS |
| C0687 | RSA | payload=78, variant=46 | valid signature; tamper rejected | PASS |
| C0688 | RSA | payload=79, variant=47 | valid signature; tamper rejected | PASS |
| C0689 | RSA | payload=80, variant=48 | valid signature; tamper rejected | PASS |
| C0690 | RSA | payload=81, variant=49 | valid signature; tamper rejected | PASS |
| C0691 | RSA | payload=82, variant=50 | valid signature; tamper rejected | PASS |
| C0692 | RSA | payload=83, variant=51 | valid signature; tamper rejected | PASS |
| C0693 | RSA | payload=84, variant=52 | valid signature; tamper rejected | PASS |
| C0694 | RSA | payload=85, variant=53 | valid signature; tamper rejected | PASS |
| C0695 | RSA | payload=86, variant=54 | valid signature; tamper rejected | PASS |
| C0696 | RSA | payload=87, variant=55 | valid signature; tamper rejected | PASS |
| C0697 | RSA | payload=88, variant=56 | valid signature; tamper rejected | PASS |
| C0698 | RSA | payload=89, variant=57 | valid signature; tamper rejected | PASS |
| C0699 | RSA | payload=90, variant=58 | valid signature; tamper rejected | PASS |
| C0700 | RSA | payload=91, variant=59 | valid signature; tamper rejected | PASS |
| C0701 | RSA | payload=92, variant=60 | valid signature; tamper rejected | PASS |
| C0702 | RSA | payload=93, variant=61 | valid signature; tamper rejected | PASS |
| C0703 | RSA | payload=94, variant=62 | valid signature; tamper rejected | PASS |
| C0704 | RSA | payload=95, variant=63 | valid signature; tamper rejected | PASS |
| C0705 | RSA | payload=96, variant=64 | valid signature; tamper rejected | PASS |
| C0706 | RSA | payload=97, variant=65 | valid signature; tamper rejected | PASS |
| C0707 | RSA | payload=98, variant=66 | valid signature; tamper rejected | PASS |
| C0708 | RSA | payload=99, variant=67 | valid signature; tamper rejected | PASS |
| C0709 | RSA | payload=100, variant=68 | valid signature; tamper rejected | PASS |
| C0710 | RSA | payload=32, variant=69 | valid signature; tamper rejected | PASS |
| C0711 | RSA | payload=33, variant=70 | valid signature; tamper rejected | PASS |
| C0712 | RSA | payload=34, variant=71 | valid signature; tamper rejected | PASS |
| C0713 | RSA | payload=35, variant=72 | valid signature; tamper rejected | PASS |
| C0714 | RSA | payload=36, variant=73 | valid signature; tamper rejected | PASS |
| C0715 | RSA | payload=37, variant=74 | valid signature; tamper rejected | PASS |
| C0716 | RSA | payload=38, variant=75 | valid signature; tamper rejected | PASS |
| C0717 | RSA | payload=39, variant=76 | valid signature; tamper rejected | PASS |
| C0718 | RSA | payload=40, variant=77 | valid signature; tamper rejected | PASS |
| C0719 | RSA | payload=41, variant=78 | valid signature; tamper rejected | PASS |
| C0720 | RSA | payload=42, variant=79 | valid signature; tamper rejected | PASS |
| C0721 | RSA | payload=43, variant=80 | valid signature; tamper rejected | PASS |
| C0722 | RSA | payload=44, variant=81 | valid signature; tamper rejected | PASS |
| C0723 | RSA | payload=45, variant=82 | valid signature; tamper rejected | PASS |
| C0724 | RSA | payload=46, variant=83 | valid signature; tamper rejected | PASS |
| C0725 | RSA | payload=47, variant=84 | valid signature; tamper rejected | PASS |
| C0726 | RSA | payload=48, variant=85 | valid signature; tamper rejected | PASS |
| C0727 | RSA | payload=49, variant=86 | valid signature; tamper rejected | PASS |
| C0728 | RSA | payload=50, variant=87 | valid signature; tamper rejected | PASS |
| C0729 | RSA | payload=51, variant=88 | valid signature; tamper rejected | PASS |
| C0730 | RSA | payload=52, variant=89 | valid signature; tamper rejected | PASS |
| C0731 | RSA | payload=53, variant=90 | valid signature; tamper rejected | PASS |
| C0732 | RSA | payload=54, variant=91 | valid signature; tamper rejected | PASS |
| C0733 | RSA | payload=55, variant=92 | valid signature; tamper rejected | PASS |
| C0734 | RSA | payload=56, variant=93 | valid signature; tamper rejected | PASS |
| C0735 | RSA | payload=57, variant=94 | valid signature; tamper rejected | PASS |
| C0736 | RSA | payload=58, variant=95 | valid signature; tamper rejected | PASS |
| C0737 | RSA | payload=59, variant=96 | valid signature; tamper rejected | PASS |
| C0738 | RSA | payload=60, variant=97 | valid signature; tamper rejected | PASS |
| C0739 | RSA | payload=61, variant=98 | valid signature; tamper rejected | PASS |
| C0740 | RSA | payload=62, variant=99 | valid signature; tamper rejected | PASS |
| C0741 | RSA | payload=63, variant=100 | valid signature; tamper rejected | PASS |
| C0742 | RSA | payload=64, variant=101 | valid signature; tamper rejected | PASS |
| C0743 | RSA | payload=65, variant=102 | valid signature; tamper rejected | PASS |
| C0744 | RSA | payload=66, variant=103 | valid signature; tamper rejected | PASS |
| C0745 | RSA | payload=67, variant=104 | valid signature; tamper rejected | PASS |
| C0746 | RSA | payload=68, variant=105 | valid signature; tamper rejected | PASS |
| C0747 | RSA | payload=69, variant=106 | valid signature; tamper rejected | PASS |
| C0748 | RSA | payload=70, variant=107 | valid signature; tamper rejected | PASS |
| C0749 | RSA | payload=71, variant=108 | valid signature; tamper rejected | PASS |
| C0750 | RSA | payload=72, variant=109 | valid signature; tamper rejected | PASS |
| C0751 | RSA | payload=73, variant=110 | valid signature; tamper rejected | PASS |
| C0752 | RSA | payload=74, variant=111 | valid signature; tamper rejected | PASS |
| C0753 | RSA | payload=75, variant=112 | valid signature; tamper rejected | PASS |
| C0754 | RSA | payload=76, variant=113 | valid signature; tamper rejected | PASS |
| C0755 | RSA | payload=77, variant=114 | valid signature; tamper rejected | PASS |
| C0756 | RSA | payload=78, variant=115 | valid signature; tamper rejected | PASS |
| C0757 | RSA | payload=79, variant=116 | valid signature; tamper rejected | PASS |
| C0758 | RSA | payload=80, variant=117 | valid signature; tamper rejected | PASS |
| C0759 | RSA | payload=81, variant=118 | valid signature; tamper rejected | PASS |
| C0760 | RSA | payload=82, variant=119 | valid signature; tamper rejected | PASS |
| C0761 | RSA | payload=83, variant=120 | valid signature; tamper rejected | PASS |
| C0762 | RSA | payload=84, variant=121 | valid signature; tamper rejected | PASS |
| C0763 | RSA | payload=85, variant=122 | valid signature; tamper rejected | PASS |
| C0764 | RSA | payload=86, variant=123 | valid signature; tamper rejected | PASS |
| C0765 | RSA | payload=87, variant=124 | valid signature; tamper rejected | PASS |
| C0766 | RSA | payload=88, variant=125 | valid signature; tamper rejected | PASS |
| C0767 | RSA | payload=89, variant=126 | valid signature; tamper rejected | PASS |
| C0768 | RSA | payload=90, variant=127 | valid signature; tamper rejected | PASS |
| C0769 | RSA | payload=91, variant=128 | valid signature; tamper rejected | PASS |
| C0770 | RSA | payload=92, variant=129 | valid signature; tamper rejected | PASS |
| C0771 | RSA | payload=93, variant=130 | valid signature; tamper rejected | PASS |
| C0772 | RSA | payload=94, variant=131 | valid signature; tamper rejected | PASS |
| C0773 | RSA | payload=95, variant=132 | valid signature; tamper rejected | PASS |
| C0774 | RSA | payload=96, variant=133 | valid signature; tamper rejected | PASS |
| C0775 | RSA | payload=97, variant=134 | valid signature; tamper rejected | PASS |
| C0776 | RSA | payload=98, variant=135 | valid signature; tamper rejected | PASS |
| C0777 | RSA | payload=99, variant=136 | valid signature; tamper rejected | PASS |
| C0778 | RSA | payload=100, variant=137 | valid signature; tamper rejected | PASS |
| C0779 | RSA | payload=32, variant=138 | valid signature; tamper rejected | PASS |
| C0780 | RSA | payload=33, variant=139 | valid signature; tamper rejected | PASS |
| C0781 | PAYLOAD-LENGTH | bytes=0 | reject before PIN verification | PASS |
| C0782 | PAYLOAD-LENGTH | bytes=1 | reject before PIN verification | PASS |
| C0783 | PAYLOAD-LENGTH | bytes=2 | reject before PIN verification | PASS |
| C0784 | PAYLOAD-LENGTH | bytes=3 | reject before PIN verification | PASS |
| C0785 | PAYLOAD-LENGTH | bytes=4 | reject before PIN verification | PASS |
| C0786 | PAYLOAD-LENGTH | bytes=5 | reject before PIN verification | PASS |
| C0787 | PAYLOAD-LENGTH | bytes=6 | reject before PIN verification | PASS |
| C0788 | PAYLOAD-LENGTH | bytes=7 | reject before PIN verification | PASS |
| C0789 | PAYLOAD-LENGTH | bytes=8 | reject before PIN verification | PASS |
| C0790 | PAYLOAD-LENGTH | bytes=9 | reject before PIN verification | PASS |
| C0791 | PAYLOAD-LENGTH | bytes=10 | reject before PIN verification | PASS |
| C0792 | PAYLOAD-LENGTH | bytes=11 | reject before PIN verification | PASS |
| C0793 | PAYLOAD-LENGTH | bytes=12 | reject before PIN verification | PASS |
| C0794 | PAYLOAD-LENGTH | bytes=13 | reject before PIN verification | PASS |
| C0795 | PAYLOAD-LENGTH | bytes=14 | reject before PIN verification | PASS |
| C0796 | PAYLOAD-LENGTH | bytes=15 | reject before PIN verification | PASS |
| C0797 | PAYLOAD-LENGTH | bytes=16 | reject before PIN verification | PASS |
| C0798 | PAYLOAD-LENGTH | bytes=17 | reject before PIN verification | PASS |
| C0799 | PAYLOAD-LENGTH | bytes=18 | reject before PIN verification | PASS |
| C0800 | PAYLOAD-LENGTH | bytes=19 | reject before PIN verification | PASS |
| C0801 | PAYLOAD-LENGTH | bytes=20 | reject before PIN verification | PASS |
| C0802 | PAYLOAD-LENGTH | bytes=21 | reject before PIN verification | PASS |
| C0803 | PAYLOAD-LENGTH | bytes=22 | reject before PIN verification | PASS |
| C0804 | PAYLOAD-LENGTH | bytes=23 | reject before PIN verification | PASS |
| C0805 | PAYLOAD-LENGTH | bytes=24 | reject before PIN verification | PASS |
| C0806 | PAYLOAD-LENGTH | bytes=25 | reject before PIN verification | PASS |
| C0807 | PAYLOAD-LENGTH | bytes=26 | reject before PIN verification | PASS |
| C0808 | PAYLOAD-LENGTH | bytes=27 | reject before PIN verification | PASS |
| C0809 | PAYLOAD-LENGTH | bytes=28 | reject before PIN verification | PASS |
| C0810 | PAYLOAD-LENGTH | bytes=29 | reject before PIN verification | PASS |
| C0811 | PAYLOAD-LENGTH | bytes=30 | reject before PIN verification | PASS |
| C0812 | PAYLOAD-LENGTH | bytes=31 | reject before PIN verification | PASS |
| C0813 | PAYLOAD-LENGTH | bytes=101 | reject before PIN verification | PASS |
| C0814 | PAYLOAD-LENGTH | bytes=102 | reject before PIN verification | PASS |
| C0815 | PAYLOAD-LENGTH | bytes=103 | reject before PIN verification | PASS |
| C0816 | PAYLOAD-LENGTH | bytes=104 | reject before PIN verification | PASS |
| C0817 | PAYLOAD-LENGTH | bytes=105 | reject before PIN verification | PASS |
| C0818 | PAYLOAD-LENGTH | bytes=106 | reject before PIN verification | PASS |
| C0819 | PAYLOAD-LENGTH | bytes=107 | reject before PIN verification | PASS |
| C0820 | PAYLOAD-LENGTH | bytes=108 | reject before PIN verification | PASS |
| C0821 | PAYLOAD-LENGTH | bytes=109 | reject before PIN verification | PASS |
| C0822 | PAYLOAD-LENGTH | bytes=110 | reject before PIN verification | PASS |
| C0823 | PAYLOAD-LENGTH | bytes=111 | reject before PIN verification | PASS |
| C0824 | PAYLOAD-LENGTH | bytes=112 | reject before PIN verification | PASS |
| C0825 | PAYLOAD-LENGTH | bytes=113 | reject before PIN verification | PASS |
| C0826 | PAYLOAD-LENGTH | bytes=114 | reject before PIN verification | PASS |
| C0827 | PAYLOAD-LENGTH | bytes=115 | reject before PIN verification | PASS |
| C0828 | PAYLOAD-LENGTH | bytes=116 | reject before PIN verification | PASS |
| C0829 | PAYLOAD-LENGTH | bytes=117 | reject before PIN verification | PASS |
| C0830 | PAYLOAD-LENGTH | bytes=118 | reject before PIN verification | PASS |
| C0831 | PAYLOAD-LENGTH | bytes=119 | reject before PIN verification | PASS |
| C0832 | PAYLOAD-LENGTH | bytes=120 | reject before PIN verification | PASS |
| C0833 | PAYLOAD-LENGTH | bytes=121 | reject before PIN verification | PASS |
| C0834 | PAYLOAD-LENGTH | bytes=122 | reject before PIN verification | PASS |
| C0835 | PAYLOAD-LENGTH | bytes=123 | reject before PIN verification | PASS |
| C0836 | PAYLOAD-LENGTH | bytes=124 | reject before PIN verification | PASS |
| C0837 | PAYLOAD-LENGTH | bytes=125 | reject before PIN verification | PASS |
| C0838 | PAYLOAD-LENGTH | bytes=126 | reject before PIN verification | PASS |
| C0839 | PAYLOAD-LENGTH | bytes=127 | reject before PIN verification | PASS |
| C0840 | PAYLOAD-LENGTH | bytes=128 | reject before PIN verification | PASS |
| C0841 | PAYLOAD-LENGTH | bytes=129 | reject before PIN verification | PASS |
| C0842 | PAYLOAD-LENGTH | bytes=130 | reject before PIN verification | PASS |
| C0843 | PAYLOAD-LENGTH | bytes=131 | reject before PIN verification | PASS |
| C0844 | PAYLOAD-LENGTH | bytes=132 | reject before PIN verification | PASS |
| C0845 | PAYLOAD-LENGTH | bytes=133 | reject before PIN verification | PASS |
| C0846 | PAYLOAD-LENGTH | bytes=134 | reject before PIN verification | PASS |
| C0847 | PAYLOAD-LENGTH | bytes=135 | reject before PIN verification | PASS |
| C0848 | PAYLOAD-LENGTH | bytes=136 | reject before PIN verification | PASS |
| C0849 | PAYLOAD-LENGTH | bytes=137 | reject before PIN verification | PASS |
| C0850 | PAYLOAD-LENGTH | bytes=138 | reject before PIN verification | PASS |
| C0851 | PAYLOAD-LENGTH | bytes=139 | reject before PIN verification | PASS |
| C0852 | PAYLOAD-LENGTH | bytes=140 | reject before PIN verification | PASS |
| C0853 | PAYLOAD-LENGTH | bytes=141 | reject before PIN verification | PASS |
| C0854 | PAYLOAD-LENGTH | bytes=142 | reject before PIN verification | PASS |
| C0855 | PAYLOAD-LENGTH | bytes=143 | reject before PIN verification | PASS |
| C0856 | PAYLOAD-LENGTH | bytes=144 | reject before PIN verification | PASS |
| C0857 | PAYLOAD-LENGTH | bytes=145 | reject before PIN verification | PASS |
| C0858 | PAYLOAD-LENGTH | bytes=146 | reject before PIN verification | PASS |
| C0859 | PAYLOAD-LENGTH | bytes=147 | reject before PIN verification | PASS |
| C0860 | PAYLOAD-LENGTH | bytes=148 | reject before PIN verification | PASS |
| C0861 | PAYLOAD-LENGTH | bytes=149 | reject before PIN verification | PASS |
| C0862 | PAYLOAD-LENGTH | bytes=150 | reject before PIN verification | PASS |
| C0863 | PAYLOAD-LENGTH | bytes=151 | reject before PIN verification | PASS |
| C0864 | PAYLOAD-LENGTH | bytes=152 | reject before PIN verification | PASS |
| C0865 | PAYLOAD-LENGTH | bytes=153 | reject before PIN verification | PASS |
| C0866 | PAYLOAD-LENGTH | bytes=154 | reject before PIN verification | PASS |
| C0867 | PAYLOAD-LENGTH | bytes=155 | reject before PIN verification | PASS |
| C0868 | PAYLOAD-LENGTH | bytes=156 | reject before PIN verification | PASS |
| C0869 | PAYLOAD-LENGTH | bytes=157 | reject before PIN verification | PASS |
| C0870 | PAYLOAD-LENGTH | bytes=158 | reject before PIN verification | PASS |
| C0871 | PAYLOAD-LENGTH | bytes=159 | reject before PIN verification | PASS |
| C0872 | PAYLOAD-LENGTH | bytes=160 | reject before PIN verification | PASS |
| C0873 | PAYLOAD-LENGTH | bytes=161 | reject before PIN verification | PASS |
| C0874 | PAYLOAD-LENGTH | bytes=162 | reject before PIN verification | PASS |
| C0875 | PAYLOAD-LENGTH | bytes=163 | reject before PIN verification | PASS |
| C0876 | PAYLOAD-LENGTH | bytes=164 | reject before PIN verification | PASS |
| C0877 | PAYLOAD-LENGTH | bytes=165 | reject before PIN verification | PASS |
| C0878 | PAYLOAD-LENGTH | bytes=166 | reject before PIN verification | PASS |
| C0879 | PAYLOAD-LENGTH | bytes=167 | reject before PIN verification | PASS |
| C0880 | PAYLOAD-LENGTH | bytes=168 | reject before PIN verification | PASS |
| C0881 | PIN-FORMAT | non-digit variant=0 | reject before APDU | PASS |
| C0882 | PIN-FORMAT | non-digit variant=1 | reject before APDU | PASS |
| C0883 | PIN-FORMAT | non-digit variant=2 | reject before APDU | PASS |
| C0884 | PIN-FORMAT | non-digit variant=3 | reject before APDU | PASS |
| C0885 | PIN-FORMAT | non-digit variant=4 | reject before APDU | PASS |
| C0886 | PIN-FORMAT | non-digit variant=5 | reject before APDU | PASS |
| C0887 | PIN-FORMAT | non-digit variant=6 | reject before APDU | PASS |
| C0888 | PIN-FORMAT | non-digit variant=7 | reject before APDU | PASS |
| C0889 | PIN-FORMAT | non-digit variant=8 | reject before APDU | PASS |
| C0890 | PIN-FORMAT | non-digit variant=9 | reject before APDU | PASS |
| C0891 | PIN-FORMAT | non-digit variant=10 | reject before APDU | PASS |
| C0892 | PIN-FORMAT | non-digit variant=11 | reject before APDU | PASS |
| C0893 | PIN-FORMAT | non-digit variant=12 | reject before APDU | PASS |
| C0894 | PIN-FORMAT | non-digit variant=13 | reject before APDU | PASS |
| C0895 | PIN-FORMAT | non-digit variant=14 | reject before APDU | PASS |
| C0896 | PIN-FORMAT | non-digit variant=15 | reject before APDU | PASS |
| C0897 | PIN-FORMAT | non-digit variant=16 | reject before APDU | PASS |
| C0898 | PIN-FORMAT | non-digit variant=17 | reject before APDU | PASS |
| C0899 | PIN-FORMAT | non-digit variant=18 | reject before APDU | PASS |
| C0900 | PIN-FORMAT | non-digit variant=19 | reject before APDU | PASS |
| C0901 | PIN-FORMAT | non-digit variant=20 | reject before APDU | PASS |
| C0902 | PIN-FORMAT | non-digit variant=21 | reject before APDU | PASS |
| C0903 | PIN-FORMAT | non-digit variant=22 | reject before APDU | PASS |
| C0904 | PIN-FORMAT | non-digit variant=23 | reject before APDU | PASS |
| C0905 | PIN-FORMAT | non-digit variant=24 | reject before APDU | PASS |
| C0906 | PIN-FORMAT | non-digit variant=25 | reject before APDU | PASS |
| C0907 | PIN-FORMAT | non-digit variant=26 | reject before APDU | PASS |
| C0908 | PIN-FORMAT | non-digit variant=27 | reject before APDU | PASS |
| C0909 | PIN-FORMAT | non-digit variant=28 | reject before APDU | PASS |
| C0910 | PIN-FORMAT | non-digit variant=29 | reject before APDU | PASS |
| C0911 | PIN-FORMAT | non-digit variant=30 | reject before APDU | PASS |
| C0912 | PIN-FORMAT | non-digit variant=31 | reject before APDU | PASS |
| C0913 | PIN-FORMAT | non-digit variant=32 | reject before APDU | PASS |
| C0914 | PIN-FORMAT | non-digit variant=33 | reject before APDU | PASS |
| C0915 | PIN-FORMAT | non-digit variant=34 | reject before APDU | PASS |
| C0916 | PIN-FORMAT | non-digit variant=35 | reject before APDU | PASS |
| C0917 | PIN-FORMAT | non-digit variant=36 | reject before APDU | PASS |
| C0918 | PIN-FORMAT | non-digit variant=37 | reject before APDU | PASS |
| C0919 | PIN-FORMAT | non-digit variant=38 | reject before APDU | PASS |
| C0920 | PIN-FORMAT | non-digit variant=39 | reject before APDU | PASS |
| C0921 | PIN-FORMAT | non-digit variant=40 | reject before APDU | PASS |
| C0922 | PIN-FORMAT | non-digit variant=41 | reject before APDU | PASS |
| C0923 | PIN-FORMAT | non-digit variant=42 | reject before APDU | PASS |
| C0924 | PIN-FORMAT | non-digit variant=43 | reject before APDU | PASS |
| C0925 | PIN-FORMAT | non-digit variant=44 | reject before APDU | PASS |
| C0926 | PIN-FORMAT | non-digit variant=45 | reject before APDU | PASS |
| C0927 | PIN-FORMAT | non-digit variant=46 | reject before APDU | PASS |
| C0928 | PIN-FORMAT | non-digit variant=47 | reject before APDU | PASS |
| C0929 | PIN-FORMAT | non-digit variant=48 | reject before APDU | PASS |
| C0930 | PIN-FORMAT | non-digit variant=49 | reject before APDU | PASS |
| C0931 | PIN-FORMAT | non-digit variant=50 | reject before APDU | PASS |
| C0932 | PIN-FORMAT | non-digit variant=51 | reject before APDU | PASS |
| C0933 | PIN-FORMAT | non-digit variant=52 | reject before APDU | PASS |
| C0934 | PIN-FORMAT | non-digit variant=53 | reject before APDU | PASS |
| C0935 | PIN-FORMAT | non-digit variant=54 | reject before APDU | PASS |
| C0936 | PIN-FORMAT | non-digit variant=55 | reject before APDU | PASS |
| C0937 | PIN-FORMAT | non-digit variant=56 | reject before APDU | PASS |
| C0938 | PIN-FORMAT | non-digit variant=57 | reject before APDU | PASS |
| C0939 | PIN-FORMAT | non-digit variant=58 | reject before APDU | PASS |
| C0940 | PIN-FORMAT | non-digit variant=59 | reject before APDU | PASS |
| C0941 | PIN-FORMAT | non-digit variant=60 | reject before APDU | PASS |
| C0942 | PIN-FORMAT | non-digit variant=61 | reject before APDU | PASS |
| C0943 | PIN-FORMAT | non-digit variant=62 | reject before APDU | PASS |
| C0944 | PIN-FORMAT | non-digit variant=63 | reject before APDU | PASS |
| C0945 | PIN-FORMAT | non-digit variant=64 | reject before APDU | PASS |
| C0946 | PIN-FORMAT | non-digit variant=65 | reject before APDU | PASS |
| C0947 | PIN-FORMAT | non-digit variant=66 | reject before APDU | PASS |
| C0948 | PIN-FORMAT | non-digit variant=67 | reject before APDU | PASS |
| C0949 | PIN-FORMAT | non-digit variant=68 | reject before APDU | PASS |
| C0950 | PIN-FORMAT | non-digit variant=69 | reject before APDU | PASS |
| C0951 | PIN-FORMAT | non-digit variant=70 | reject before APDU | PASS |
| C0952 | PIN-FORMAT | non-digit variant=71 | reject before APDU | PASS |
| C0953 | PIN-FORMAT | non-digit variant=72 | reject before APDU | PASS |
| C0954 | PIN-FORMAT | non-digit variant=73 | reject before APDU | PASS |
| C0955 | PIN-FORMAT | non-digit variant=74 | reject before APDU | PASS |
| C0956 | PIN-FORMAT | non-digit variant=75 | reject before APDU | PASS |
| C0957 | PIN-FORMAT | non-digit variant=76 | reject before APDU | PASS |
| C0958 | PIN-FORMAT | non-digit variant=77 | reject before APDU | PASS |
| C0959 | PIN-FORMAT | non-digit variant=78 | reject before APDU | PASS |
| C0960 | PIN-FORMAT | non-digit variant=79 | reject before APDU | PASS |
| C0961 | PIN-FORMAT | non-digit variant=80 | reject before APDU | PASS |
| C0962 | PIN-FORMAT | non-digit variant=81 | reject before APDU | PASS |
| C0963 | PIN-FORMAT | non-digit variant=82 | reject before APDU | PASS |
| C0964 | PIN-FORMAT | non-digit variant=83 | reject before APDU | PASS |
| C0965 | PIN-FORMAT | non-digit variant=84 | reject before APDU | PASS |
| C0966 | PIN-FORMAT | non-digit variant=85 | reject before APDU | PASS |
| C0967 | PIN-FORMAT | non-digit variant=86 | reject before APDU | PASS |
| C0968 | PIN-FORMAT | non-digit variant=87 | reject before APDU | PASS |
| C0969 | PIN-FORMAT | non-digit variant=88 | reject before APDU | PASS |
| C0970 | PIN-FORMAT | non-digit variant=89 | reject before APDU | PASS |
| C0971 | PIN-FORMAT | non-digit variant=90 | reject before APDU | PASS |
| C0972 | PIN-FORMAT | non-digit variant=91 | reject before APDU | PASS |
| C0973 | PIN-FORMAT | non-digit variant=92 | reject before APDU | PASS |
| C0974 | PIN-FORMAT | non-digit variant=93 | reject before APDU | PASS |
| C0975 | PIN-FORMAT | non-digit variant=94 | reject before APDU | PASS |
| C0976 | PIN-FORMAT | non-digit variant=95 | reject before APDU | PASS |
| C0977 | PIN-FORMAT | non-digit variant=96 | reject before APDU | PASS |
| C0978 | PIN-FORMAT | non-digit variant=97 | reject before APDU | PASS |
| C0979 | PIN-FORMAT | non-digit variant=98 | reject before APDU | PASS |
| C0980 | PIN-FORMAT | non-digit variant=99 | reject before APDU | PASS |
| C0981 | APDU-CLA | CLA=1 | 6E00 | PASS |
| C0982 | APDU-CLA | CLA=2 | 6E00 | PASS |
| C0983 | APDU-CLA | CLA=3 | 6E00 | PASS |
| C0984 | APDU-CLA | CLA=4 | 6E00 | PASS |
| C0985 | APDU-CLA | CLA=5 | 6E00 | PASS |
| C0986 | APDU-CLA | CLA=6 | 6E00 | PASS |
| C0987 | APDU-CLA | CLA=7 | 6E00 | PASS |
| C0988 | APDU-CLA | CLA=8 | 6E00 | PASS |
| C0989 | APDU-CLA | CLA=9 | 6E00 | PASS |
| C0990 | APDU-CLA | CLA=10 | 6E00 | PASS |
| C0991 | APDU-CLA | CLA=11 | 6E00 | PASS |
| C0992 | APDU-CLA | CLA=12 | 6E00 | PASS |
| C0993 | APDU-CLA | CLA=13 | 6E00 | PASS |
| C0994 | APDU-CLA | CLA=14 | 6E00 | PASS |
| C0995 | APDU-CLA | CLA=15 | 6E00 | PASS |
| C0996 | APDU-CLA | CLA=16 | 6E00 | PASS |
| C0997 | APDU-CLA | CLA=17 | 6E00 | PASS |
| C0998 | APDU-CLA | CLA=18 | 6E00 | PASS |
| C0999 | APDU-CLA | CLA=19 | 6E00 | PASS |
| C1000 | APDU-CLA | CLA=20 | 6E00 | PASS |
| C1001 | APDU-CLA | CLA=21 | 6E00 | PASS |
| C1002 | APDU-CLA | CLA=22 | 6E00 | PASS |
| C1003 | APDU-CLA | CLA=23 | 6E00 | PASS |
| C1004 | APDU-CLA | CLA=24 | 6E00 | PASS |
| C1005 | APDU-CLA | CLA=25 | 6E00 | PASS |
| C1006 | APDU-CLA | CLA=26 | 6E00 | PASS |
| C1007 | APDU-CLA | CLA=27 | 6E00 | PASS |
| C1008 | APDU-CLA | CLA=28 | 6E00 | PASS |
| C1009 | APDU-CLA | CLA=29 | 6E00 | PASS |
| C1010 | APDU-CLA | CLA=30 | 6E00 | PASS |
| C1011 | APDU-CLA | CLA=31 | 6E00 | PASS |
| C1012 | APDU-CLA | CLA=32 | 6E00 | PASS |
| C1013 | APDU-CLA | CLA=33 | 6E00 | PASS |
| C1014 | APDU-CLA | CLA=34 | 6E00 | PASS |
| C1015 | APDU-CLA | CLA=35 | 6E00 | PASS |
| C1016 | APDU-CLA | CLA=36 | 6E00 | PASS |
| C1017 | APDU-CLA | CLA=37 | 6E00 | PASS |
| C1018 | APDU-CLA | CLA=38 | 6E00 | PASS |
| C1019 | APDU-CLA | CLA=39 | 6E00 | PASS |
| C1020 | APDU-CLA | CLA=40 | 6E00 | PASS |
| C1021 | APDU-CLA | CLA=41 | 6E00 | PASS |
| C1022 | APDU-CLA | CLA=42 | 6E00 | PASS |
| C1023 | APDU-CLA | CLA=43 | 6E00 | PASS |
| C1024 | APDU-CLA | CLA=44 | 6E00 | PASS |
| C1025 | APDU-CLA | CLA=45 | 6E00 | PASS |
| C1026 | APDU-CLA | CLA=46 | 6E00 | PASS |
| C1027 | APDU-CLA | CLA=47 | 6E00 | PASS |
| C1028 | APDU-CLA | CLA=48 | 6E00 | PASS |
| C1029 | APDU-CLA | CLA=49 | 6E00 | PASS |
| C1030 | APDU-CLA | CLA=50 | 6E00 | PASS |
| C1031 | APDU-CLA | CLA=51 | 6E00 | PASS |
| C1032 | APDU-CLA | CLA=52 | 6E00 | PASS |
| C1033 | APDU-CLA | CLA=53 | 6E00 | PASS |
| C1034 | APDU-CLA | CLA=54 | 6E00 | PASS |
| C1035 | APDU-CLA | CLA=55 | 6E00 | PASS |
| C1036 | APDU-CLA | CLA=56 | 6E00 | PASS |
| C1037 | APDU-CLA | CLA=57 | 6E00 | PASS |
| C1038 | APDU-CLA | CLA=58 | 6E00 | PASS |
| C1039 | APDU-CLA | CLA=59 | 6E00 | PASS |
| C1040 | APDU-CLA | CLA=60 | 6E00 | PASS |
| C1041 | APDU-CLA | CLA=61 | 6E00 | PASS |
| C1042 | APDU-CLA | CLA=62 | 6E00 | PASS |
| C1043 | APDU-CLA | CLA=63 | 6E00 | PASS |
| C1044 | APDU-CLA | CLA=64 | 6E00 | PASS |
| C1045 | APDU-CLA | CLA=65 | 6E00 | PASS |
| C1046 | APDU-CLA | CLA=66 | 6E00 | PASS |
| C1047 | APDU-CLA | CLA=67 | 6E00 | PASS |
| C1048 | APDU-CLA | CLA=68 | 6E00 | PASS |
| C1049 | APDU-CLA | CLA=69 | 6E00 | PASS |
| C1050 | APDU-CLA | CLA=70 | 6E00 | PASS |
| C1051 | APDU-CLA | CLA=71 | 6E00 | PASS |
| C1052 | APDU-CLA | CLA=72 | 6E00 | PASS |
| C1053 | APDU-CLA | CLA=73 | 6E00 | PASS |
| C1054 | APDU-CLA | CLA=74 | 6E00 | PASS |
| C1055 | APDU-CLA | CLA=75 | 6E00 | PASS |
| C1056 | APDU-CLA | CLA=76 | 6E00 | PASS |
| C1057 | APDU-CLA | CLA=77 | 6E00 | PASS |
| C1058 | APDU-CLA | CLA=78 | 6E00 | PASS |
| C1059 | APDU-CLA | CLA=79 | 6E00 | PASS |
| C1060 | APDU-CLA | CLA=80 | 6E00 | PASS |
| C1061 | APDU-CLA | CLA=81 | 6E00 | PASS |
| C1062 | APDU-CLA | CLA=82 | 6E00 | PASS |
| C1063 | APDU-CLA | CLA=83 | 6E00 | PASS |
| C1064 | APDU-CLA | CLA=84 | 6E00 | PASS |
| C1065 | APDU-CLA | CLA=85 | 6E00 | PASS |
| C1066 | APDU-CLA | CLA=86 | 6E00 | PASS |
| C1067 | APDU-CLA | CLA=87 | 6E00 | PASS |
| C1068 | APDU-CLA | CLA=88 | 6E00 | PASS |
| C1069 | APDU-CLA | CLA=89 | 6E00 | PASS |
| C1070 | APDU-CLA | CLA=90 | 6E00 | PASS |
| C1071 | APDU-CLA | CLA=91 | 6E00 | PASS |
| C1072 | APDU-CLA | CLA=92 | 6E00 | PASS |
| C1073 | APDU-CLA | CLA=93 | 6E00 | PASS |
| C1074 | APDU-CLA | CLA=94 | 6E00 | PASS |
| C1075 | APDU-CLA | CLA=95 | 6E00 | PASS |
| C1076 | APDU-CLA | CLA=96 | 6E00 | PASS |
| C1077 | APDU-CLA | CLA=97 | 6E00 | PASS |
| C1078 | APDU-CLA | CLA=98 | 6E00 | PASS |
| C1079 | APDU-CLA | CLA=99 | 6E00 | PASS |
| C1080 | APDU-CLA | CLA=100 | 6E00 | PASS |
| C1081 | PARALLEL | 32 concurrent reads/signatures | serialized sessions, valid signatures | PASS |
| C1082 | LIFECYCLE | PIN block and admin reset | lock after five failures; reset rotates identity | PASS |
| C1083 | SECRET-CLEANUP | invalid challenge | clear PIN on validation error | PASS |
| C1084 | SECRET-CLEANUP | invalid new PIN | clear both PIN arrays | PASS |
| C1085 | SECRET-CLEANUP | invalid reset PIN | clear PUK on validation error | PASS |
| C1086 | SECRET-CLEANUP | oversized profile | clear PUK on validation error | PASS |
| C1087 | TRANSPORT-FAULT | absent | structured CARD_NOT_AVAILABLE | PASS |
| C1088 | TRANSPORT-FAULT | null | structured INVALID_APDU_RESPONSE | PASS |
| C1089 | TRANSPORT-FAULT | short | structured INVALID_APDU_RESPONSE | PASS |
| C1090 | TRANSPORT-FAULT | card-id | structured INVALID_CARD_ID | PASS |
| C1091 | TRANSPORT-FAULT | modulus | structured INVALID_MODULUS_LENGTH | PASS |
| C1092 | TRANSPORT-FAULT | exponent | structured INVALID_EXPONENT | PASS |
| C1093 | TRANSPORT-FAULT | signature | structured INVALID_SIGNATURE_LENGTH | PASS |
| C1094 | TRANSPORT-FAULT | missing-applet | structured APPLET_NOT_FOUND | PASS |
| C1095 | TRANSPORT-FAULT | removed | structured CARD_NOT_AVAILABLE | PASS |
| C1096 | PUK | five wrong PUKs | block provisioning; preserve profile | PASS |

## Hợp đồng nạp và nhận dữ liệu

| Thao tác | Agent HTTP | APDU | Đầu vào và đầu ra |
|---|---|---|---|
| Nhận diện | GET /card/identity | SELECT, 10, 20, 21 | Card ID 16 byte, modulus RSA 256 byte, exponent. Agent tạo publicKeySpki và fingerprint SHA-256 |
| Nạp hồ sơ | POST /card/provision | 44 rồi 52 | adminPuk và 4 trường hồ sơ. Agent chuẩn hóa UTF-8, thẻ mã hóa AES rồi lưu |
| Đọc hồ sơ | GET /card/profile | 54 | Thẻ giải mã AES và trả dữ liệu rõ. Agent tách 4 trường và trả JSON |
| Ký xác thực | POST /card/sign | 40 rồi 30 | Base64 challenge 32–100 byte và PIN. Trả chữ ký RSA-2048 256 byte dạng Base64 |
| Đổi PIN | POST /card/change-pin | 40 rồi 42 | PIN hiện tại và PIN mới 6–12 chữ số. PIN cũ hết hiệu lực |
| Reset | POST /card/reset | 44 rồi 50 | MOCK đổi Card ID, RSA, AES, xóa hồ sơ và đặt PIN. Applet hiện chưa hỗ trợ 50 |

## Luồng đăng ký và đăng nhập

1. Quản trị viên xác minh người nhận, đọc Card ID và public key, đối chiếu fingerprint.
2. Nạp hồ sơ qua agent. Hồ sơ trên thẻ dùng để hiển thị, quyền truy cập được backend quyết định.
3. Gán thẻ cho tài khoản. Backend lưu Card ID, public key, transport, credential và trạng thái.
4. Khi đăng nhập, backend tạo challenge ngẫu nhiên có hạn 60 giây và gắn với tài khoản, credential.
5. Agent gửi PIN tới thẻ rồi yêu cầu thẻ ký đúng raw bytes của challenge đã giải Base64.
6. Backend xác minh chữ ký, trạng thái tài khoản/thẻ, hạn credential và challenge. Challenge thành công được tiêu thụ một lần. Tài khoản có MFA tiếp tục bước MFA trước khi cấp phiên.
7. Sau reset, dùng enrollment challenge và chữ ký proof-of-possession của khóa mới để reprovision. Nếu đồng bộ backend thất bại, dùng lại định danh mới và xin challenge mới. Tránh reset lại để thử đồng bộ.

## Kết quả rà soát và sửa

- Bổ sung AES cho phần lưu hồ sơ trong mock và applet. Ma trận kiểm tra ciphertext trong bộ nhớ mock, độ dài block và việc đổi IV khi nạp lại cùng hồ sơ.
- Xóa mảng PIN/PUK cả khi validation thất bại trước khi giao tiếp thẻ. Xóa payload và bản sao APDU gửi sau thao tác.
- Giải phóng khóa CardClient kể cả khi disconnect phát sinh ngoại lệ. Ma trận có 32 tác vụ đồng thời trong một trường hợp kiểm thử.
- Kiểm tra phản hồi APDU rỗng, quá ngắn, sai độ dài Card ID/modulus/chữ ký, exponent rỗng, thiếu applet và mất thẻ. Các tình huống này dùng transport tiêm lỗi.
- Giao diện từ chối khi transport agent không khớp loại đầu đọc đã chọn. Bộ test liên kết đã cập nhật bước đặt mật khẩu trước khi thiết lập TOTP.
- Các dữ liệu nhị phân không hợp lệ được giữ ở môi trường mock. Bộ kiểm thử không gửi lệnh reset tới thẻ thật.

## Chạy lại

Từ thư mục backend chạy lệnh PowerShell sau. Script biên dịch agent và test bằng JDK đang cài, chạy kiểm tra vòng đời, sau đó chạy hai seed và cập nhật file này.

```powershell
.\kma-card-agent\test.ps1
```

Mỗi lượt seed có 1.096 trường hợp. Hai seed tương ứng 2.192 lượt thực thi. Một số trường hợp chứa nhiều assertion. Số lượng này không đại diện cho mọi trạng thái phần cứng hoặc mọi khả năng tấn công.


Các seed đã chạy thành công trong lượt này gồm 20261202, 20261203. Bảng chi tiết ghi lượt seed cuối cùng. Mỗi seed thay đổi dữ liệu nhị phân được sinh trong các nhóm APDU và RSA.

