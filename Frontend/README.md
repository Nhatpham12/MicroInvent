# MicroInvent Frontend

React, TypeScript, and Vite frontend.

## Run locally

```powershell
npm ci
npm run dev
```

## Current screens

- `/login` — login form
- `/forgot-password` — email, OTP, and new-password flow
- `/catalog/products`
- `/catalog/groups`
- `/catalog/suppliers`
- `/catalog/customers`
- `/admin/audit-logs` — nhật ký thao tác (lọc ngày, người, hành động, đối tượng; xem before/after)
- `/admin/backups` — lịch sử backup + nút "Backup ngay" (tự cập nhật khi đang chạy)

Màn admin mặc định dùng dữ liệu mẫu. Gọi backend thật: tạo `.env.local` với `VITE_API_MODE=api`, chạy gateway ở
`localhost:8080` (vite proxy `/api`, `/ws`), đặt access token vào `localStorage["microinvent.accessToken"]` (tạm, tới
khi màn đăng nhập gọi API).

Deploy: `Dockerfile` build FE rồi phục vụ bằng Caddy (xem `Backend/docker-compose.prod.yml`, `Docs/deploy/`).

Catalog screens currently use local sample data. Create and edit actions only update the current browser session; API integration is not connected yet.

## Validation

```powershell
npm run build
npm run lint
```
