# MicroInvent – BFF (Backend for Frontend)

Lớp đứng giữa trình duyệt (React) và `api-gateway` (:8080). Node ≥ 22, TypeScript, Fastify.

```
Trình duyệt ──cookie phiên (HttpOnly)──▶ BFF :3000 ──Bearer JWT, X-Tenant-Id, X-Forwarded-For──▶ api-gateway :8080
```

## Vì sao có BFF

| Việc | Cách làm |
|---|---|
| **Giữ token ở server** | Login qua BFF; `accessToken`/`refreshToken` chỉ nằm trong bộ nhớ BFF. Trình duyệt chỉ nhận cookie `mi_sid` (id ngẫu nhiên, `HttpOnly`, `SameSite=Strict`, `Secure` khi `COOKIE_SECURE=true`) nên XSS không lấy được token. |
| **Refresh một lần** | Backend xoay vòng refresh token. Nhiều request cùng gặp 401 dùng chung MỘT lần refresh, không bị đăng xuất oan. Token sắp hết hạn (< 15 giây) được refresh trước. |
| **IP client** | Gateway giới hạn tốc độ theo IP (quên mật khẩu/OTP 10 lần/phút) và `identity-service` ghi IP đăng nhập. BFF gửi IP thật qua `X-Forwarded-For` (lấy từ socket, chỉ tin `X-Forwarded-For` của proxy trong `TRUST_PROXY`). |
| **Header** | Chỉ chuyển `Authorization` (BFF đặt), `Content-Type`, `Idempotency-Key`, `X-Warehouse-Id`, `X-Tenant-Id` (chỉ API chưa đăng nhập, lấy từ `DEFAULT_TENANT`). `X-User-*`, `X-Internal-Key` của client bị bỏ. |
| **CSRF** | Request ghi (POST/PUT/PATCH/DELETE) bắt buộc có header `X-Requested-With`, và `Origin` (nếu có) phải thuộc `ALLOWED_ORIGINS`; cộng với cookie `SameSite=Strict`. |
| **Ghép dữ liệu** | Sản phẩm kèm tồn khả dụng (inventory-service) và tên nhóm; tab "Dưới ngưỡng tồn"; danh sách nhóm cho ô chọn; tên kho mặc định trong `me`. |
| **Khuôn lỗi** | Giữ nguyên `{ success, data, meta, error }` của backend (kể cả `error.details` theo trường). Gateway lỗi/không chạy → `503 SERVICE_UNAVAILABLE`; phản hồi lạ (HTML, stack trace) không bao giờ lọt ra client. |

## API (tất cả dưới `/api`)

| Method | Đường dẫn | Ghi chú |
|---|---|---|
| POST | `/auth/login` | `{username, password}` → `{user}` + cookie phiên |
| POST | `/auth/logout` | thu hồi refresh token, xóa phiên |
| GET | `/auth/me` | người dùng hiện tại + `defaultWarehouse` |
| POST | `/auth/forgot-password` · `/auth/verify-otp` · `/auth/reset-password` | công khai, qua BFF để gateway thấy IP thật |
| GET | `/catalog/lookups` | `{groups:[{id,code,name}]}` |
| GET/POST/PUT/DELETE | `/catalog/products[/:id]` | list: `keyword, groupId, hasSerial, tab=all\|serial\|low-stock, page, size ≤ 50, sort`; mỗi dòng có `group`, `stockAvailable` (`null` nếu inventory lỗi) |
| GET/POST/PUT/DELETE | `/catalog/product-groups[/:id]` | BFF sắp xếp + phân trang (backend trả cả danh sách); không có GET `/:id` |
| GET/POST/PUT/DELETE | `/catalog/suppliers[/:id]` | số tài khoản bị che (`******6789`) gửi lại khi sửa sẽ bị BFF bỏ để không ghi đè số thật |
| GET/POST/PUT/DELETE | `/catalog/customers[/:id]` | tương tự với `idCardNo`; lọc `customerType` |
| GET | `/notifications/unread-count` | chấm đỏ ở chuông |
| GET | `/health` | |

Chưa có (ngoài phạm vi các màn hiện tại): ảnh/Excel sản phẩm, kho, phiếu nhập/xuất, WebSocket thông báo.

Giới hạn đã biết:
- Tab "Dưới ngưỡng tồn" lấy `GET /stocks/low` (theo từng kho), gộp theo sản phẩm, tối đa 50 sản phẩm (`meta.truncated`); backend chưa có API lọc sản phẩm theo danh sách id nên BFF phải gọi từng sản phẩm.
- Phiên lưu trong bộ nhớ một tiến trình: restart BFF thì người dùng đăng nhập lại; chạy nhiều bản BFF cần sticky session hoặc đổi sang kho phiên dùng chung (Redis).

## Chạy

```powershell
cd Bff
copy .env.example .env      # sửa nếu gateway không ở localhost:8080
npm ci
npm run dev                 # http://localhost:3000
npm test                    # 33 test với gateway giả
npm run typecheck
```

Frontend dev (`Frontend/`, `npm run dev`) đã proxy `/api` → `http://localhost:3000` (đổi bằng biến `BFF_URL`).
Chạy cùng docker compose: `docker compose up -d --build bff` trong `Backend/` (cổng 3000).

Backend phải chạy profile `dev` để có tài khoản demo (xem `Backend/README.md`).
