# UAT phần Nhật (T51 – W10) và cách chạy kiểm tra tự động

Kế hoạch chỉ có 9 tuần; tuần này (W10, 01–07/12/2026) Nhật làm phần việc còn lại của mình trong **T51 – UAT theo
tiêu chí SRS mục 8** (chức năng, hiệu năng ≤ 500 ms p95, bảo mật, sửa lỗi Critical/High) và **T54 – tài liệu**
(README, OpenAPI cuối). Quân và Nghĩa kiểm phần của mình theo cùng mẫu ghi lỗi ở mục 4.

## 1. Kiểm tra tự động (`Backend/deploy/uat/uat_check.py`)

Chỉ cần Python 3.9+ (không cài thêm thư viện). Chạy **sau khi** hệ thống đã lên và đã nạp dữ liệu demo
(`deploy.sh seed` hoặc `seed_demo.py`), vì script đăng nhập bằng các tài khoản demo `quanly`, `ketoan`, `thukho.hn`,
`banhang.hn`...

Windows cmd (máy dev, gateway ở cổng 8080):

```bat
cd D:\MicroInvent\Backend
set GATEWAY_URL=http://localhost:8080
set ADMIN_PASSWORD=Admin@123
set DEMO_PASSWORD=<mật khẩu đã dùng khi chạy seed_demo.py>
python deploy\uat\uat_check.py all --report ..\Docs\uat\ket-qua-uat-tu-dong.md
```

Trên VPS demo (qua Caddy, kiểm thêm HTTPS / HSTS):

```bash
cd Backend
GATEWAY_URL=https://demo.tenmien.vn ADMIN_PASSWORD=<mật khẩu ADMIN> DEMO_PASSWORD=<DEMO_PASSWORD trong .env> python3 deploy/uat/uat_check.py all \
  --report ../Docs/uat/ket-qua-uat-tu-dong.md
```

| Chế độ | Kiểm gì |
|---|---|
| `security` | Không token / JWT giả / `alg=none` / token rác → 401; sai mật khẩu và user không tồn tại trả cùng mã lỗi; `/internal/**`, `/actuator/env` không ra ngoài; chuỗi SQL injection không gây 500; CORS không cho origin lạ; phân quyền vai trò (bán hàng, thủ kho gọi API quản trị → 403); header `X-User-Roles: ADMIN` giả bị bỏ qua; phân quyền kho (thủ kho HN01 xem DN01 → 403); mật khẩu yếu bị từ chối; sai 5 lần → khóa (423) và có dòng `LOCK` trong Nhật ký; quên mật khẩu bị rate limit 429; (HTTPS) có HSTS, `nosniff`, HTTP chuyển sang HTTPS |
| `perf` | 14 API đọc chính (đăng nhập, sản phẩm, tồn kho, phiếu nhập/xuất, công nợ, dashboard, báo cáo, thông báo, nhật ký, người dùng), mỗi API 200 request với 10 luồng song song; đạt khi **p95 ≤ 500 ms** và không có lỗi |
| `all` | Cả hai |

Ghi chú:

- Gateway giới hạn 20 request/giây/người (burst 40). Script gặp 429 sẽ chờ rồi gửi lại (không tính thời gian) và báo
  số lần; muốn đo đúng 10 luồng song song thì lúc đo đặt tạm `RATE_LIMIT_PER_SECOND=1000`, `RATE_LIMIT_BURST=2000` cho
  api-gateway (trong `.env`) rồi trả lại sau.
- Mục khóa tài khoản tạo một tài khoản tạm `uat.lock.<thời điểm>` rồi vô hiệu hóa nó; mục quên mật khẩu gửi tới email
  không tồn tại nên không có thư nào được gửi.
- Mã thoát 0 = tất cả đạt, 1 = có mục không đạt (dùng được trong CI).

Kết quả lần chạy thử đầu: [ket-qua-uat-tu-dong-2026-12-02.md](ket-qua-uat-tu-dong-2026-12-02.md) – 40/40 đạt
(26 mục bảo mật, 14 API hiệu năng, p95 cao nhất là đăng nhập ~410 ms do bcrypt, các API đọc ≤ 85 ms).

## 2. Kịch bản kiểm tay – phần Nhật

Đăng nhập bằng tài khoản demo trên FE (hoặc Swagger `/swagger-ui.html`). Cột "Kết quả" ghi Đạt / Lỗi + mã lỗi ở mục 4.

| # | Chức năng (SRS) | Bước | Kết quả mong đợi |
|---|---|---|---|
| N01 | Đăng nhập (3.1.1) | Đăng nhập đúng / sai 5 lần / chờ 5 phút | Đúng → vào Dashboard; sai lần 5 → báo khóa tạm kèm giờ mở; hết 5 phút đăng nhập lại được |
| N02 | Quên mật khẩu OTP (3.1.1) | Nhập email → lấy OTP trong Mailpit (`/mailpit`) → đặt mật khẩu mới | OTP 6 số, hết hạn 5 phút, sai 5 lần bị chặn; đặt xong các phiên cũ bị đăng xuất |
| N03 | Người dùng (3.1.2, 3.10.3) | ADMIN tạo thủ kho gán 1 kho (chỉ xem), sửa vai trò, vô hiệu hóa, mở khóa, đặt lại mật khẩu | Thủ kho chỉ thấy kho được gán, không ghi được khi "chỉ xem"; tài khoản vô hiệu hóa bị đăng xuất ngay |
| N04 | Cấu hình hệ thống | Đổi `MAX_FAILED_LOGIN`, `DEBT_OVERDUE_DAYS` | Giá trị mới có hiệu lực; giá trị âm / chữ bị từ chối |
| N05 | Danh mục (3.2) | Thêm / sửa / xóa mềm sản phẩm, nhóm, NCC (STK bị che), khách hàng; nhập Excel sản phẩm; tải ảnh | Mã trùng bị chặn; Excel lỗi báo đúng dòng; STK NCC / CCCD khách bị che (`******6789`) với vai trò ngoài ADMIN / MANAGER / ACCOUNTANT |
| N06 | Thanh toán & công nợ (3.6) | Thu tiền phiếu xuất (tiền mặt, chuyển khoản, trừ cọc), hoàn tiền; trả tiền NCC cho phiếu nhập | Trạng thái UNPAID → PARTIAL → PAID; vượt số còn phải thu bị chặn; công nợ quá `DEBT_OVERDUE_DAYS` (mặc định 30) ngày nằm trong lọc "quá hạn" |
| N07 | Bảo hành | Tra cứu theo serial / mã SP | Đúng ngày hết hạn bảo hành theo phiếu xuất |
| N08 | Cảnh báo (3.9) | Xuất hàng xuống dưới ngưỡng; giữ hàng sắp hết hạn; công nợ quá hạn | Chuông có thông báo realtime đúng kho; người không thuộc kho không nhận |
| N09 | Báo cáo + Dashboard (3.8) | Mở 6 tab báo cáo, lọc kho / thời gian; dashboard 7 ngày | Số liệu khớp phiếu đã tạo; thủ kho chỉ thấy kho mình |
| N10 | Xuất Excel / PDF | Xuất báo cáo tồn kho, doanh thu | File tải được, tiếng Việt đúng font, có dòng `EXPORT` trong Nhật ký |
| N11 | Backup (admin) | Bấm backup thủ công, tải file | Trạng thái SUCCESS, file `.sql.gz` mở được |
| N12 | Nhật ký thao tác | Lọc theo người, dịch vụ, hành động | Có dòng cho: đăng nhập, khóa tài khoản, tạo / sửa / vô hiệu hóa người dùng, gán kho, đổi mật khẩu, đổi cấu hình, danh mục, thu / chi tiền, xuất file, backup |
| N13 | Hiệu năng (8) | `uat_check.py perf` trên VPS | p95 ≤ 500 ms mọi API trong bảng |
| N14 | Bảo mật (8) | `uat_check.py security` trên VPS (HTTPS) | Tất cả đạt |

## 3. Nhật ký thao tác bổ sung trong W10

Trước W10 chỉ catalog-service và report-service ghi Nhật ký. W10 thêm (event `audit.log` ghi vào `outbox_events`
cùng transaction với thao tác, nên thao tác lỗi / rollback thì không có dòng nhật ký):

| Dịch vụ | action | entity | Ghi khi |
|---|---|---|---|
| identity-service | `LOGIN` | USER | Đăng nhập thành công (lần sai lẻ chỉ ở `login_histories` / thống kê truy cập) |
| identity-service | `LOCK` | USER | Bị khóa tạm do sai mật khẩu liên tiếp (`after`: `lockedUntil`, `failedAttempts`) |
| identity-service | `LOGOUT` | USER | Đăng xuất |
| identity-service | `CREATE`, `UPDATE` | USER | Tạo / sửa người dùng (`before` / `after`: username, email, họ tên, SĐT, vai trò, kho) |
| identity-service | `DISABLE`, `ENABLE`, `UNLOCK` | USER | Đổi trạng thái / mở khóa |
| identity-service | `ASSIGN_WAREHOUSES` | USER | Gán kho, quyền ghi, kho mặc định |
| identity-service | `CHANGE_PASSWORD`, `RESET_PASSWORD`, `ADMIN_RESET_PASSWORD` | USER | Tự đổi / đặt lại qua OTP / admin đặt lại (không bao giờ ghi mật khẩu) |
| identity-service | `UPDATE` | SYSTEM_SETTING | Đổi cấu hình (chỉ các key thực sự đổi) |
| sales-service | `PAYMENT_IN`, `PAYMENT_OUT` | PAYMENT | Thu tiền khách / NCC hoàn (IN), trả NCC / hoàn khách (OUT); `warehouseId` = kho của chứng từ |

Còn thiếu (phần của Quân, ghi vào bảng lỗi để làm tiếp): inventory-service (kho, giữ hàng, chuyển kho, kiểm kê),
procurement-service (phiếu nhập), sales-service phiếu xuất, rental-service chưa phát `audit.log`. Mẫu dùng lại được:
`IdentityAudit` / `PaymentAudit` (copy, đổi `SERVICE`), cần bảng `outbox_events` + `microinvent.outbox.enabled: true`.

## 4. Mẫu ghi lỗi UAT

| Mã | Mức (Critical / High / Medium / Low) | Màn / API | Bước tái hiện | Thực tế | Mong đợi | Người sửa | Trạng thái |
|---|---|---|---|---|---|---|---|
| UAT-01 | Medium | Nhật ký thao tác | Tạo kho, giữ hàng, phiếu nhập / xuất / chuyển | Không có dòng nhật ký | Có dòng CREATE / CONFIRM... | Quân | Mở |

Theo T51: sửa hết Critical / High trước bàn giao 25/12; Medium / Low ghi vào "hạn chế" trong báo cáo đồ án nếu không kịp.
