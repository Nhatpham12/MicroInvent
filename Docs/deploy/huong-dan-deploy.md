# Hướng dẫn deploy demo (T52 – W9, Nhật)

Mục tiêu: 1 VPS Linux chạy toàn bộ hệ thống bằng Docker Compose, truy cập qua **https://DOMAIN** (chứng chỉ Let's
Encrypt tự động), có sẵn dữ liệu demo 3 kho.

```
Internet ──443/80──▶ web (Caddy: HTTPS + FE React build sẵn)
                       ├── /api/*, /ws, /swagger-ui ─▶ api-gateway:8080 ─▶ 10 service (Eureka)
                       └── /mailpit/ ─▶ mailpit:8025 (hộp thư OTP demo, có mật khẩu)
MySQL, RabbitMQ, Redis, Eureka, các service: chỉ trong mạng Docker, không mở cổng ra ngoài.
```

## 1. Chuẩn bị

| Hạng mục | Yêu cầu |
|---|---|
| VPS | Ubuntu 22.04/24.04, **8 GB RAM**, 4 vCPU, 40 GB SSD (4 GB RAM chạy được nếu thêm 4 GB swap và hạ `-Xmx256m`, nhưng chậm) |
| Phần mềm | Docker Engine 24+, Docker Compose **2.24+** (`docker compose version`), git, openssl |
| Tên miền | Bản ghi **A** `DOMAIN` → IP VPS (vd `demo.microinvent.id.vn`). Chưa có tên miền: dùng `<IP>.sslip.io` |
| Tường lửa | Mở 22, 80, 443 (TCP) + 443/UDP. Không mở 3306, 5672, 8080... |

```bash
curl -fsSL https://get.docker.com | sh          # cài Docker + compose plugin
sudo usermod -aG docker $USER && newgrp docker
git clone https://github.com/Nhatpham12/MicroInvent.git && cd MicroInvent/Backend
```

## 2. Cấu hình

```bash
./deploy/deploy.sh init demo.microinvent.id.vn ban@email.com
```

Lệnh này tạo `Backend/.env` từ `deploy/.env.prod.example`, sinh ngẫu nhiên mật khẩu MySQL / RabbitMQ / Mailpit,
`JWT_SECRET`, `INTERNAL_API_KEY`, `CATALOG_ENCRYPTION_KEY`, mật khẩu ADMIN đầu tiên, và điền DOMAIN / CORS. Mở `.env`
kiểm lại; **sao lưu file `.env`** ở nơi an toàn (mất `CATALOG_ENCRYPTION_KEY` = không đọc lại được STK NCC / CCCD).

Các biến quan trọng:

| Biến | Ý nghĩa |
|---|---|
| `DOMAIN`, `ACME_EMAIL` | Tên miền + email nhận thông báo chứng chỉ |
| `BOOTSTRAP_ADMIN_USERNAME/EMAIL/PASSWORD` | identity-service tạo ADMIN này khi tenant **chưa có ADMIN nào** (đã có thì bỏ qua, không đổi mật khẩu) |
| `DEMO_PASSWORD` | Mật khẩu chung các tài khoản demo do script seed tạo |
| `MAILPIT_UI_AUTH` | `user:matkhau` đăng nhập https://DOMAIN/mailpit/ để xem email OTP quên mật khẩu |
| `JAVA_OPTS` | Heap mỗi JVM (mặc định `-Xmx320m`, 11 JVM ≈ 5 GB) |

Không dùng profile `dev` trên VPS (`SPRING_PROFILES_ACTIVE` để mặc định `prod`): profile dev có khóa mặc định công khai
và tài khoản `admin / Admin@123`.

## 3. Chạy

```bash
./deploy/deploy.sh up      # lần đầu ~10–15 phút (build Maven 11 module + FE)
./deploy/deploy.sh ps      # mọi container "running"; mysql, rabbitmq "healthy"
./deploy/deploy.sh logs identity-service   # thấy: "đã tạo tài khoản ADMIN đầu tiên 'admin'"
```

Đợi 1–3 phút cho các service đăng ký Eureka rồi mở https://DOMAIN (FE), https://DOMAIN/swagger-ui.html (API).

## 4. Dữ liệu demo 3 kho

```bash
./deploy/deploy.sh seed
```

Script `deploy/seed/seed_demo.py` (Python chuẩn, chạy trong container `python:3.12-alpine`) gọi **API thật** qua gateway,
nên tồn kho, sự kiện RabbitMQ, báo cáo, dashboard, công nợ và nhật ký thao tác đều sinh ra như người dùng thao tác:

- 3 kho: **HN01** Kho Hà Nội (MAIN), **DN01** Kho Đà Nẵng, **HCM01** Kho TP. Hồ Chí Minh.
- 4 nhóm, 13 sản phẩm (2 sản phẩm có serial: laptop, mini PC – tra bảo hành được), 3 NCC, 5 khách hàng.
- 8 tài khoản (mật khẩu `DEMO_PASSWORD`): `quanly` (MANAGER), `ketoan` (ACCOUNTANT), `thukho.hn|dn|hcm`
  (STOREKEEPER), `banhang.hn|dn|hcm` (SALES) – mỗi thủ kho / bán hàng chỉ được gán kho của mình.
- 7 phiếu nhập đã xác nhận (ngày chứng từ lùi 2–25 ngày, do thủ kho từng kho lập), 9 phiếu xuất bán đã xuất kho (bán hàng lập,
  thủ kho xác nhận + xuất), thanh toán đủ / một phần / chưa trả (kế toán ghi nhận) → có công nợ, có sản phẩm dưới ngưỡng.

Chạy lại an toàn: thứ đã có (theo mã) thì bỏ qua; phiếu demo chỉ tạo khi kho chưa có phiếu ghi chú `[demo-seed]`.
Báo cáo tính theo thời điểm xác nhận / xuất kho thật nên số nhập – xuất – doanh thu demo nằm ở ngày chạy seed; các ngày sau có số liệu khi demo thao tác thêm.

Đăng nhập lần đầu bằng ADMIN rồi **đổi mật khẩu** (`PUT /api/v1/auth/change-password`).

## 5. Vận hành

| Việc | Lệnh |
|---|---|
| Cập nhật code mới | `./deploy/deploy.sh pull` (git pull + build lại + chạy lại) |
| Xem log | `./deploy/deploy.sh logs [service]` |
| Dừng | `./deploy/deploy.sh down` (dữ liệu nằm trong volume, không mất) |
| Xóa sạch làm lại từ đầu | `docker compose -f docker-compose.yml -f docker-compose.prod.yml down -v` rồi `up` + `seed`. Xóa DB thì phải xóa cả Redis (lệnh này làm cả hai): Redis giữ khóa idempotency `RECEIPT:<id>:confirm`..., còn sót thì phiếu mới trùng id sẽ không cộng tồn |
| Backup | Tự động 02:00 hằng ngày + nút "Backup ngay" (màn Sao lưu dữ liệu); file ở `Backend/backups/<tenant>/` trên VPS – nên chép thêm ra ngoài VPS |
| Khôi phục | `gunzip -c backups/tigernet/backup_....sql.gz \| docker compose exec -T mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD"` rồi `docker compose exec redis redis-cli FLUSHALL` (xóa khóa idempotency 24h, nếu không phiếu tạo lại trùng id sau khi khôi phục có thể không cộng/trừ tồn) |
| Xem email OTP | https://DOMAIN/mailpit/ (tài khoản `MAILPIT_UI_AUTH`) |

## 6. Sự cố thường gặp

- **Trình duyệt báo lỗi chứng chỉ / Caddy log `challenge failed`**: DNS chưa trỏ đúng IP hoặc cổng 80 bị chặn. Kiểm
  `dig +short DOMAIN`, mở cổng 80/443 rồi `docker compose ... restart web`.
- **502 / 503 ngay sau khi chạy**: service chưa đăng ký Eureka xong, đợi 1–2 phút.
- **Service tự tắt, log `OutOfMemoryError`**: VPS thiếu RAM – thêm swap hoặc hạ `JAVA_OPTS` (-Xmx256m).
- **Không có tài khoản ADMIN**: `BOOTSTRAP_ADMIN_PASSWORD` phải 8+ ký tự, có cả chữ và số (log identity-service báo lỗi
  nếu không đạt). Sửa `.env` rồi `docker compose ... up -d identity-service`.
- **Đổi `MYSQL_ROOT_PASSWORD` sau khi đã chạy**: MySQL chỉ đọc biến này lần đầu tạo volume – phải đổi trong MySQL rồi
  sửa cả `DB_PASSWORD`.

## 7. Thử trên máy (không cần tên miền)

Trong `.env` đặt `DOMAIN=localhost` (Caddy tự cấp chứng chỉ nội bộ, trình duyệt cảnh báo – bấm tiếp tục) rồi chạy như
trên; Windows dùng Docker Desktop + Git Bash, hoặc gõ thẳng lệnh compose:

```
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d --build
docker compose -f docker-compose.yml -f docker-compose.prod.yml --profile seed run --rm seed
```
