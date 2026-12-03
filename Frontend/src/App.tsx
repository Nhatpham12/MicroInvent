import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom'
import CatalogPage from './features/catalog/CatalogPage'
import AuthPage from './features/auth/AuthPage'
import ReceiptPage from './features/receipts/ReceiptPage'
import ExportPage from './features/exports/ExportPage'
import HoldPage from './features/holds/HoldPage'
import TransferPage from './features/transfers/TransferPage'
import RentalPage from './features/rentals/RentalPage'
import SalesReturnPage from './features/sales-returns/SalesReturnPage'
import StocktakePage from './features/stocktakes/StocktakePage'
import PaymentsPage from './features/payments/PaymentsPage'
import WarehousePage from './features/warehouses/WarehousePage'
import UsersPage from './features/users/UsersPage'
import DashboardPage from './features/dashboard/DashboardPage'
import ReportsPage from './features/reports/ReportsPage'
import NotificationsPage from './features/notifications/NotificationsPage'
import WarrantiesPage from './features/warranties/WarrantiesPage'
import SystemSettingsPage from './features/settings/SystemSettingsPage'
import AuditLogPage from './features/audit-log/AuditLogPage'
import BackupsPage from './features/backups/BackupsPage'

function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="/login" element={<AuthPage mode="login" />} />
        <Route path="/forgot-password" element={<AuthPage mode="forgot" />} />
        <Route path="/dashboard" element={<DashboardPage />} />
        <Route path="/reports" element={<ReportsPage />} />
        <Route path="/notifications" element={<NotificationsPage />} />
        <Route path="/warranties" element={<WarrantiesPage />} />
        <Route path="/settings" element={<SystemSettingsPage />} />
        <Route path="/audit-log" element={<AuditLogPage />} />
        <Route path="/backups" element={<BackupsPage />} />
        <Route path="/catalog/:kind" element={<CatalogPage />} />
        <Route path="/receipts" element={<ReceiptPage mode="list" />} />
        <Route path="/receipts/new" element={<ReceiptPage mode="form" />} />
        <Route path="/receipts/:id/edit" element={<ReceiptPage mode="form" />} />
        <Route path="/receipts/:id" element={<ReceiptPage mode="detail" />} />
        <Route path="/exports" element={<ExportPage mode="list" />} />
        <Route path="/exports/new" element={<ExportPage mode="form" />} />
        <Route path="/exports/:id/edit" element={<ExportPage mode="form" />} />
        <Route path="/exports/:id" element={<ExportPage mode="detail" />} />
        <Route path="/holds" element={<HoldPage />} />
        <Route path="/transfers" element={<TransferPage />} />
        <Route path="/rentals" element={<RentalPage />} />
        <Route path="/sales-returns" element={<SalesReturnPage />} />
        <Route path="/stocktakes" element={<StocktakePage />} />
        <Route path="/payments" element={<PaymentsPage />} />
        <Route path="/warehouses" element={<WarehousePage />} />
        <Route path="/admin/users" element={<UsersPage />} />
        <Route path="*" element={<Navigate to="/login" replace />} />
      </Routes>
    </BrowserRouter>
  )
}

export default App
