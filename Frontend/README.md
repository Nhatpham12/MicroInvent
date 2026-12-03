# MicroInvent Frontend

React, TypeScript, and Vite frontend.

## Run locally

```powershell
npm ci
npm run dev
```

## Current screens

- `/dashboard` — operational summary, pending-work list, recent sample activity, and shortcuts
- `/reports` — sample receipt/export, rental, transfer, and catalog-stock summaries
- `/notifications` — sample notification center with unread filters and read-state actions
- `/warranties` — sample warranty-term catalog and warranty export lookup
- `/settings` — read-only view of seeded backend configuration defaults
- `/audit-log` — filtered activity view reconstructed from local sample stores
- `/backups` — backup/restore integration status and operational requirements
- `/login` — login form
- `/forgot-password` — email, OTP, and new-password flow
- `/catalog/products`
- `/catalog/groups`
- `/catalog/suppliers`
- `/catalog/customers`
- `/receipts` — receipt list, draft creation/editing, details, confirm/cancel
- `/exports` — export slip list, create/edit, detail, and status actions
- `/holds` — inventory hold list, manual hold creation, extension, and release
- `/transfers` — transfer list, draft creation, approval, shipment, and receipt workflow
- `/rentals` — rental and loan contracts, partial returns, and return history
- `/sales-returns` — sales return/exchange records, return quantities, and draft completion
- `/stocktakes` — stocktake snapshots, physical counts, discrepancy review, and mock approval
- `/payments` — receivables, payables, refunds, and payment transaction history
- `/warehouses` — warehouse directory, contact details, default warehouse, and lifecycle status
- `/admin/users` — user and warehouse-permission management screens

Dashboard, reports, notifications, warranties, settings, audit log, backup status, catalog, receipt, export, hold, transfer, rental, sales-return, stocktake, payment, warehouse, and user-management screens currently use local sample data or integration status. Reported document values are not recognized revenue or cash flow, catalog stock is not warehouse-level inventory, notification state resets on reload, warranty coverage dates are not available in the frontend data, settings are not loaded from or saved to the backend, the activity view is not a complete immutable audit log, and backup/restore actions are disabled until backend support exists.
Changes only update the current browser session; API integration is not connected yet.
See [OPEN-QUESTIONS.md](./OPEN-QUESTIONS.md) for unresolved business rules and integration contracts.

## Validation

```powershell
npm run build
npm run lint
npm test
```
