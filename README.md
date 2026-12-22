# MicroInvent – Hệ thống quản lý kho đa kho (microservice)

Đồ án xây lại hệ thống quản lý kho TigerNet (SRS v1.1) theo kiến trúc microservice: nhiều kho, phân quyền theo vai
trò và theo kho, nhập / xuất / giữ hàng / chuyển kho / cho thuê / đổi trả / kiểm kê, thanh toán – công nợ, cảnh báo
realtime, báo cáo – dashboard, xuất Excel / PDF, backup và nhật ký thao tác.

| | |
|---|---|
| Backend | Java 21, Spring Boot 3.5, Spring Cloud (Eureka, Gateway, OpenFeign), JPA + Flyway, RabbitMQ, Redis, MySQL 8 |
| Frontend | React + TypeScript + Vite, BFF Node.js (Fastify) giữ phiên đăng nhập |
| Triển khai | Docker Compose, Caddy (HTTPS tự động) |
| Nhóm | Nhật (backend 1: gateway, identity, catalog, report, thanh toán, deploy), Quân (backend 2: kho, nhập / xuất, chuyển kho, thuê, kiểm kê), Nghĩa (Figma + frontend) |

Sơ đồ kiến trúc: [Docs/diagrams/01-kien-truc-he-thong.png](Docs/diagrams/01-kien-truc-he-thong.png) · Thiết kế:
[Docs/Thiet_ke_he_thong.md](Docs/Thiet_ke_he_thong.md)

## Cấu trúc repo

```
MicroInvent/
├── Backend/    Maven multi-module: libs/ (common-lib, tenant-starter), platform/ (discovery, gateway), services/ (10 service)
├── Bff/        Backend-for-Frontend (Node.js + Fastify): phiên đăng nhập bằng cookie HttpOnly, gọi gateway thay FE
├── Frontend/   React Vite
└── Docs/       kế hoạch, thiết kế, database, sơ đồ, OpenAPI, tài liệu API, deploy, UAT
```

| Service | Cổng | Chức năng |
|---|---|---|
| api-gateway | 8080 | Cửa vào duy nhất `/api/v1/**`, xác thực JWT, rate limit, CORS, Swagger gộp |
| discovery-server | 8761 | Eureka |
| identity-service | 8081 | Đăng nhập, OTP quên mật khẩu, người dùng, vai trò, gán kho, cấu hình |
| catalog-service | 8082 | Sản phẩm, nhóm, nhà cung cấp, khách hàng, ảnh, nhập Excel |
| inventory-service | 8083 | Kho, tồn kho, serial, giữ hàng, chuyển kho, kiểm kê |
| procurement-service | 8084 | Phiếu nhập |
| sales-service | 8085 | Phiếu xuất, đổi trả, thanh toán, công nợ, bảo hành |
| rental-service | 8086 | Cho thuê / cho mượn |
| report-service | 8087 | Báo cáo, dashboard, cảnh báo định kỳ, xuất Excel / PDF, backup, nhật ký thao tác |
| notification-service | 8088 | Thông báo realtime (WebSocket STOMP) + email |
| file-service / tenant-service | 8089 / 8090 | File đính kèm / quản lý tenant |

Luồng gọi API từ trình duyệt:

```
Frontend (React/Vite :5173) ─/api─▶ Bff (Node :3000) ─/api/v1─▶ api-gateway (:8080) ─▶ các service
```

FE không cầm token: BFF giữ access / refresh token ở server, trả cho trình duyệt cookie `mi_sid` (HttpOnly,
SameSite=Strict), tự refresh khi hết hạn, lọc tham số và chuẩn hóa lỗi. Xem [Bff/README.md](Bff/README.md).

Chi tiết module, cơ chế đa tenant, phân quyền, thư viện dùng chung: [Backend/README.md](Backend/README.md).

## Chạy trên máy (Windows cmd)

Cần: JDK 21, Docker Desktop, Node 22.

```bat
cd D:\MicroInvent\Backend
copy .env.example .env
docker compose up -d --build
```

Lần đầu build mất vài phút. Khi xong: gateway `http://localhost:8080`, Swagger gộp
`http://localhost:8080/swagger-ui.html`, Eureka `http://localhost:8761`, hộp thư OTP (Mailpit) `http://localhost:8025`.

BFF (cửa sổ cmd thứ hai):

```bat
cd D:\MicroInvent\Bff
copy .env.example .env
npm ci
npm run dev
```

Frontend (cửa sổ thứ ba, Vite chuyển `/api` sang BFF ở `localhost:3000`):

```bat
cd D:\MicroInvent\Frontend
npm ci
npm run dev
```

Mở `http://localhost:5173`. Đăng nhập, danh mục sản phẩm / nhóm / NCC / khách hàng gọi API thật qua BFF; màn nào chưa
nối API thì dùng dữ liệu mẫu; nối backend thật: tạo `Frontend\.env.local`
với `VITE_API_MODE=api` (xem [Frontend/README.md](Frontend/README.md)).

Tài khoản (profile `dev`): `admin / Admin@123`, `thukho / Thukho@123`, `banhang / Thukho@123`. Muốn có dữ liệu 3 kho
(HN01, DN01, HCM01) và tài khoản theo vai trò (`quanly`, `ketoan`, `thukho.hn`, `banhang.hn`..., mật khẩu chung tự đặt
qua `DEMO_PASSWORD`, 8+ ký tự có chữ và số – repo không ghi sẵn mật khẩu nào):

```bat
cd D:\MicroInvent\Backend
set GATEWAY_URL=http://localhost:8080
set ADMIN_PASSWORD=Admin@123
set DEMO_PASSWORD=<mật khẩu tự đặt>
python deploy\seed\seed_demo.py
```

## Deploy demo (VPS + HTTPS)

```bash
cd Backend
./deploy/deploy.sh init demo.tenmien.vn email@tenmien.vn
./deploy/deploy.sh up
./deploy/deploy.sh seed
```

Hướng dẫn đầy đủ: [Docs/deploy/huong-dan-deploy.md](Docs/deploy/huong-dan-deploy.md).

## Kiểm thử

| Gì | Lệnh |
|---|---|
| Unit + integration test backend | `cd Backend` rồi `mvnw.cmd clean verify` |
| Build + lint + test frontend | `cd Frontend` rồi `npm run build`, `npm run lint`, `npm test` |
| Test BFF | `cd Bff` rồi `npm test` và `npm run typecheck` |
| UAT tự động (bảo mật + p95 ≤ 500 ms) trên hệ thống đang chạy | `python deploy\uat\uat_check.py all --report ..\Docs\uat\ket-qua-uat-tu-dong.md` |

Kịch bản UAT, mẫu ghi lỗi và kết quả: [Docs/uat/huong-dan-uat.md](Docs/uat/huong-dan-uat.md).

## Tài liệu

| Tài liệu | Đường dẫn |
|---|---|
| Kế hoạch 9 tuần + chia việc + danh sách API theo người | [Docs/Ke_hoach_Do_an_Inventory_Microservice.xlsx](Docs/Ke_hoach_Do_an_Inventory_Microservice.xlsx) |
| Thiết kế hệ thống | [Docs/Thiet_ke_he_thong.md](Docs/Thiet_ke_he_thong.md) |
| Database (MySQL, mỗi service một DB) | [Docs/database/schema.sql](Docs/database/schema.sql) + `Backend/services/*/src/main/resources/db/migration` |
| OpenAPI từng service (sinh từ springdoc) | [Docs/openapi/](Docs/openapi/) – hoặc Swagger gộp ở gateway |
| Báo cáo, event, xuất file, backup, nhật ký | [Docs/api/](Docs/api/) |
| Sơ đồ (kiến trúc, ERD, luồng nghiệp vụ, sitemap) | [Docs/diagrams/](Docs/diagrams/) |
| Deploy | [Docs/deploy/huong-dan-deploy.md](Docs/deploy/huong-dan-deploy.md) |
| UAT | [Docs/uat/](Docs/uat/) |

## Quy trình Git

Nhánh `main` được bảo vệ; mỗi việc một nhánh `feature/<người>-<tuần>-<việc>` hoặc `<người>/<tuần>`, mở PR, review rồi
merge. Commit theo Conventional Commits (`feat:`, `fix:`, `docs:`...). Chi tiết: sheet "Git workflow" trong file kế
hoạch.
