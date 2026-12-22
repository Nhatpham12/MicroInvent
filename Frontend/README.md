# MicroInvent Frontend

React, TypeScript, and Vite frontend.

## Run locally

```powershell
npm ci
npm run dev
```

Copy `.env.example` to `.env` when the API gateway is not using the default local address.

## API integration

- Login, refresh, logout, forgot-password OTP, verify OTP, and reset-password use `http://localhost:8080/api/v1`.
- The tenant header defaults to `tigernet`.
- Development account: `admin / Admin@123`.

## Current screens

- `/dashboard` — operational summary, pending-work list, recent sample activity, and shortcuts
- `/reports` — sample receipt/export, rental, transfer, and catalog-stock summaries
- `/notifications` — sample notification center with unread filters and read-state actions
- `/warranties` — sample warranty-term catalog and warranty export lookup
- `/settings` — read-only view of seeded backend configuration defaults
- `/login` — demo login (`admin` / `123456`)
- `/forgot-password` — email, OTP, and new-password flow
- `/catalog/products`
- `/catalog/groups`
- `/catalog/suppliers`
- `/catalog/customers`
- `/receipts` — receipt list, draft creation/editing, details, confirm/cancel
- `/exports` — export slip list, create/edit, detail, and status actions
- `/holds` — inventory hold list, manual hold creation, extension, and release
- `/transfers` — transfer list, draft editing, approval/rejection, shipment, receipt, and per-discrepancy resolution
- `/rentals` — rental and loan contracts, partial returns, and return history
- `/sales-returns` — sales return/exchange records, return quantities, and draft completion
- `/stocktakes` — stocktake snapshots, physical counts, discrepancy review, and mock approval
- `/payments` — receivables, payables, refunds, and payment transaction history
- `/warehouses` — warehouse directory, contact details, default warehouse, and lifecycle status
- `/admin/users` — user and warehouse-permission management screens
- `/admin/audit-logs` — nhật ký thao tác (lọc ngày, người, hành động, đối tượng; xem before/after)
- `/admin/backups` — lịch sử backup + nút "Backup ngay" (tự cập nhật khi đang chạy)

Màn admin mặc định dùng dữ liệu mẫu; `VITE_API_MODE=api` để gọi backend thật.

Deploy: `Dockerfile` build FE rồi phục vụ bằng Caddy (xem `Backend/docker-compose.prod.yml`, `Docs/deploy/`).

Dashboard, reports, notifications, warranties, settings, catalog, receipt, export, hold, transfer, rental, sales-return, stocktake, payment, warehouse, and user-management screens currently use local sample data or integration status. The login/session and route/role checks are frontend-only demo behavior, not an authentication or authorization boundary; the only demo account is `admin` / `123456`. Reported document values are not recognized revenue or cash flow, catalog stock is not warehouse-level inventory, notification state resets on reload, warranty coverage dates are not available in the frontend data, and settings are not loaded from or saved to the backend.
Changes only update local sample state; API integration is not connected yet.
See [OPEN-QUESTIONS.md](./OPEN-QUESTIONS.md) for unresolved business rules and integration contracts.

## Validation

```powershell
npm run build
npm run lint
npm test
```
