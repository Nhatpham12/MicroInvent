# Kết quả kiểm tra UAT tự động

- Thời điểm: 02/12/2026 23:03 (giờ Việt Nam)
- Hệ thống: `http://localhost:8080` (tenant `tigernet`)
- Môi trường đo: chạy thử trên **1 máy 4 nhân / 15 GB RAM** (cả 12 service Java `-Xmx256m`, MariaDB 10.11, Redis,
  RabbitMQ và chính script tạo tải cùng chạy trên máy này), profile `dev`, dữ liệu `seed_demo.py` (3 kho, 13 sản phẩm,
  8 phiếu nhập, 9 phiếu xuất). Gateway chạy với `RATE_LIMIT_PER_SECOND=1000 RATE_LIMIT_BURST=2000` trong lúc đo hiệu
  năng để 10 luồng song song không bị chặn 429 (phần bảo mật đo với giới hạn mặc định).
- **Cần chạy lại trên VPS demo** sau khi deploy (`deploy.sh seed` rồi lệnh ở `Docs/uat/huong-dan-uat.md`) để có số
  liệu chính thức cho báo cáo.
- Tổng: 40 mục, không đạt: 0

## Bảo mật

| Nhóm | Mục kiểm tra | Kết quả | Chi tiết |
|---|---|---|---|
| Xác thực | Gọi API không có token → 401 | Đạt | 9 API |
| Xác thực | JWT ký bằng khóa giả (role ADMIN) → 401 | Đạt | HTTP 401 TOKEN_INVALID |
| Xác thực | JWT alg=none → 401 | Đạt | HTTP 401 TOKEN_INVALID |
| Xác thực | Token rác → 401 | Đạt | HTTP 401 |
| Xác thực | Sai mật khẩu → 401, thông báo chung, không lộ stack trace | Đạt | HTTP 401 INVALID_CREDENTIALS |
| Xác thực | Tài khoản không tồn tại trả cùng mã lỗi với sai mật khẩu (không dò được username) | Đạt | INVALID_CREDENTIALS |
| Bề mặt API | API nội bộ /internal/** không gọi được qua gateway | Đạt | 404 |
| Bề mặt API | /actuator/env không lộ ra ngoài | Đạt | HTTP 404 |
| Bề mặt API | Đường dẫn lạ → 404, không lộ stack trace | Đạt | HTTP 404 |
| Bề mặt API | Chuỗi SQL injection trong ô tìm kiếm không gây lỗi 500 | Đạt | HTTP 200 |
| CORS / header | Origin lạ không được CORS cho phép | Đạt | Access-Control-Allow-Origin=None |
| Phân quyền vai trò | Bán hàng xem danh sách người dùng → 403 | Đạt | HTTP 403 FORBIDDEN |
| Phân quyền vai trò | Thủ kho xem nhật ký thao tác → 403 | Đạt | HTTP 403 FORBIDDEN |
| Phân quyền vai trò | Thủ kho xem danh sách backup → 403 | Đạt | HTTP 403 FORBIDDEN |
| Phân quyền vai trò | Bán hàng sửa cấu hình hệ thống → 403 | Đạt | HTTP 403 FORBIDDEN |
| Phân quyền vai trò | Thủ kho xem công nợ → 403 | Đạt | HTTP 403 FORBIDDEN |
| Phân quyền vai trò | Thủ kho xem báo cáo doanh thu → 403 | Đạt | HTTP 403 FORBIDDEN |
| Phân quyền vai trò | Gửi kèm header X-User-Roles: ADMIN giả → vẫn 403 | Đạt | HTTP 403 |
| Phân quyền theo kho | Thủ kho HN01 xem tồn kho DN01 → 403 | Đạt | HTTP 403 WAREHOUSE_FORBIDDEN |
| Phân quyền theo kho | Bán hàng HN01 xem phiếu xuất DN01 → 403 | Đạt | HTTP 403 WAREHOUSE_FORBIDDEN |
| Phân quyền theo kho | Thủ kho HN01 xem dashboard DN01 → 403 | Đạt | HTTP 403 WAREHOUSE_FORBIDDEN |
| Phân quyền theo kho | Thủ kho HN01 xem tồn kho HN01 → 200 | Đạt | HTTP 200 |
| Mật khẩu / khóa tài khoản | Tạo người dùng mật khẩu yếu (123456) → 400 | Đạt | HTTP 400 VALIDATION_ERROR |
| Mật khẩu / khóa tài khoản | Sai 5 lần liên tiếp → khóa tạm, đúng mật khẩu vẫn bị từ chối (423) | Đạt | ACCOUNT_LOCKED, sau đó HTTP 423 |
| Mật khẩu / khóa tài khoản | Nhật ký thao tác ghi CREATE + LOCK của tài khoản | Đạt | CREATE, LOCK |
| Chống dò OTP | Gửi quên mật khẩu 12 lần liên tục → bị chặn 429 | Đạt | 7 lần 429 (cần Redis cho rate limit) |

## Hiệu năng (ngưỡng p95 ≤ 500 ms, 10 luồng song song)

| API | Số request | Lỗi | p50 (ms) | p95 (ms) | p99 (ms) | max (ms) | Kết quả |
|---|---|---|---|---|---|---|---|
| `POST /api/v1/auth/login` | 40 | 0 | 320 | 409 | 488 | 499 | Đạt |
| `GET /api/v1/products` | 200 | 0 | 37 | 81 | 100 | 109 | Đạt |
| `GET /api/v1/products` | 200 | 0 | 27 | 48 | 72 | 77 | Đạt |
| `GET /api/v1/stocks` | 200 | 0 | 31 | 53 | 70 | 86 | Đạt |
| `GET /api/v1/stocks/low` | 200 | 0 | 43 | 79 | 106 | 113 | Đạt |
| `GET /api/v1/exports` | 200 | 0 | 30 | 61 | 74 | 78 | Đạt |
| `GET /api/v1/receipts` | 200 | 0 | 29 | 48 | 59 | 61 | Đạt |
| `GET /api/v1/debts/customers` | 200 | 0 | 17 | 32 | 40 | 42 | Đạt |
| `GET /api/v1/dashboard` | 200 | 0 | 43 | 69 | 81 | 90 | Đạt |
| `GET /api/v1/reports/inventory` | 200 | 0 | 48 | 84 | 105 | 119 | Đạt |
| `GET /api/v1/reports/revenue` | 200 | 0 | 16 | 31 | 37 | 43 | Đạt |
| `GET /api/v1/notifications/unread-count` | 200 | 0 | 24 | 42 | 46 | 53 | Đạt |
| `GET /api/v1/audit-logs` | 200 | 0 | 20 | 30 | 34 | 43 | Đạt |
| `GET /api/v1/users` | 200 | 0 | 22 | 32 | 36 | 39 | Đạt |
