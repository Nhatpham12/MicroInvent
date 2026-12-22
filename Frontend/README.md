# MicroInvent Frontend

React, TypeScript, and Vite frontend.

## Run locally

```powershell
npm ci
npm run dev
```

Run the backend and the BFF (`../Bff`, `npm run dev`) first. Vite proxies `/api` to the BFF
(`BFF_URL`, default `http://localhost:3000`) and `/ws` to the gateway. Copy `.env.example` to `.env.local` to change options.

## API integration

- The frontend never holds tokens: it calls the BFF at `/api` with the HttpOnly session cookie `mi_sid`
  (`src/api/http.ts`, `withCredentials`, `X-Requested-With` on every request against CSRF).
- Login, logout, current user (`/api/auth/me`), forgot-password OTP, verify OTP and reset-password go through the BFF
  (`src/api/auth.ts`, `src/features/auth/authStore.ts`). Route and menu role checks use the role of the BFF session.
- Catalog screens load from the BFF. Audit log and backup screens use the BFF when `VITE_API_MODE=api`.
- Development account: `admin / Admin@123`.

## Current screens

- `/dashboard` — operational summary, pending-work list, recent sample activity, and shortcuts
- `/reports` — sample receipt/export, rental, transfer, and catalog-stock summaries
- `/notifications` — sample notification center with unread filters and read-state actions
- `/warranties` — sample warranty-term catalog and warranty export lookup
- `/settings` — read-only view of seeded backend configuration defaults
- `/login` — login through the BFF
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

Dashboard, reports, notifications, warranties, settings, receipt, export, hold, transfer, rental, sales-return, stocktake, payment, warehouse, and user-management screens currently use local sample data or integration status. Route/role checks in the frontend only hide screens; the backend still enforces permissions. Reported document values are not recognized revenue or cash flow, catalog stock is not warehouse-level inventory, notification state resets on reload, warranty coverage dates are not available in the frontend data, and settings are not loaded from or saved to the backend.
Changes only update local sample state; API integration is not connected yet.
See [OPEN-QUESTIONS.md](./OPEN-QUESTIONS.md) for unresolved business rules and integration contracts.

## Validation

```powershell
npm run build
npm run lint
npm test
```
