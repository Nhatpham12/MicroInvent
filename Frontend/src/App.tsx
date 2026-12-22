import { lazy, Suspense, useEffect } from 'react'
import { createBrowserRouter, Navigate, RouterProvider, useLocation } from 'react-router-dom'
import type { ReactNode } from 'react'
import { hasMockRole } from './features/auth/mockAuth'
import { useAuthStore } from './features/auth/authStore'

const CatalogPage = lazy(() => import('./features/catalog/CatalogPage'))
const AuthPage = lazy(() => import('./features/auth/AuthPage'))
const ReceiptPage = lazy(() => import('./features/receipts/ReceiptPage'))
const ExportPage = lazy(() => import('./features/exports/ExportPage'))
const HoldPage = lazy(() => import('./features/holds/HoldPage'))
const TransferPage = lazy(() => import('./features/transfers/TransferPage'))
const RentalPage = lazy(() => import('./features/rentals/RentalPage'))
const SalesReturnPage = lazy(() => import('./features/sales-returns/SalesReturnPage'))
const StocktakePage = lazy(() => import('./features/stocktakes/StocktakePage'))
const PaymentsPage = lazy(() => import('./features/payments/PaymentsPage'))
const WarehousePage = lazy(() => import('./features/warehouses/WarehousePage'))
const UsersPage = lazy(() => import('./features/users/UsersPage'))
const DashboardPage = lazy(() => import('./features/dashboard/DashboardPage'))
const ReportsPage = lazy(() => import('./features/reports/ReportsPage'))
const NotificationsPage = lazy(() => import('./features/notifications/NotificationsPage'))
const WarrantiesPage = lazy(() => import('./features/warranties/WarrantiesPage'))
const SystemSettingsPage = lazy(() => import('./features/settings/SystemSettingsPage'))
const AuditLogPage = lazy(() => import('./features/admin/AuditLogPage'))
const BackupPage = lazy(() => import('./features/admin/BackupPage'))

/** Trạng thái phiên lấy từ BFF (cookie HttpOnly); lần đầu mở app thì hỏi BFF một lần. */
function useSessionStatus() {
  const status = useAuthStore((state) => state.status)
  const bootstrap = useAuthStore((state) => state.bootstrap)
  useEffect(() => {
    if (status === 'loading') void bootstrap()
  }, [status, bootstrap])
  return status
}

function SessionLoading() {
  return <p className="session-loading" role="status">Đang kiểm tra phiên đăng nhập…</p>
}

function RouteAccess({ children, roles }: { children: ReactNode; roles?: readonly string[] }) {
  const location = useLocation()
  const status = useSessionStatus()
  if (status === 'loading') return <SessionLoading />
  if (status === 'anon') return <Navigate replace state={{ from: location }} to="/login" />
  if (roles && !hasMockRole(roles)) return <Navigate replace to="/dashboard" />
  return children
}

function protectedRoute(element: ReactNode, roles?: readonly string[]) {
  return <RouteAccess roles={roles}>{element}</RouteAccess>
}

function GuestOnly({ children }: { children: ReactNode }) {
  const status = useSessionStatus()
  return status === 'authed' ? <Navigate replace to="/dashboard" /> : children
}

function UnknownRoute() {
  const status = useSessionStatus()
  if (status === 'loading') return <SessionLoading />
  return <Navigate replace to={status === 'authed' ? '/dashboard' : '/login'} />
}

const router = createBrowserRouter([
  { path: '/login', element: <GuestOnly><AuthPage mode="login" /></GuestOnly> },
  { path: '/forgot-password', element: <GuestOnly><AuthPage mode="forgot" /></GuestOnly> },
  { path: '/', element: protectedRoute(<Navigate replace to="/dashboard" />) },
  { path: '/dashboard', element: protectedRoute(<DashboardPage />) },
  { path: '/reports', element: protectedRoute(<ReportsPage />) },
  { path: '/notifications', element: protectedRoute(<NotificationsPage />) },
  { path: '/warranties', element: protectedRoute(<WarrantiesPage />) },
  { path: '/settings', element: protectedRoute(<SystemSettingsPage />, ['ADMIN', 'MANAGER']) },
  { path: '/catalog/:kind', element: protectedRoute(<CatalogPage />) },
  { path: '/receipts', element: protectedRoute(<ReceiptPage mode="list" />) },
  { path: '/receipts/new', element: protectedRoute(<ReceiptPage mode="form" />) },
  { path: '/receipts/:id/edit', element: protectedRoute(<ReceiptPage mode="form" />) },
  { path: '/receipts/:id', element: protectedRoute(<ReceiptPage mode="detail" />) },
  { path: '/exports', element: protectedRoute(<ExportPage mode="list" />) },
  { path: '/exports/new', element: protectedRoute(<ExportPage mode="form" />) },
  { path: '/exports/:id/edit', element: protectedRoute(<ExportPage mode="form" />) },
  { path: '/exports/:id', element: protectedRoute(<ExportPage mode="detail" />) },
  { path: '/holds', element: protectedRoute(<HoldPage />) },
  { path: '/transfers', element: protectedRoute(<TransferPage />) },
  { path: '/rentals', element: protectedRoute(<RentalPage />) },
  { path: '/sales-returns', element: protectedRoute(<SalesReturnPage />) },
  { path: '/stocktakes', element: protectedRoute(<StocktakePage />) },
  { path: '/payments', element: protectedRoute(<PaymentsPage />, ['ADMIN', 'MANAGER', 'ACCOUNTANT']) },
  { path: '/warehouses', element: protectedRoute(<WarehousePage />) },
  { path: '/admin/users', element: protectedRoute(<UsersPage />, ['ADMIN']) },
  { path: '/admin/audit-logs', element: protectedRoute(<AuditLogPage />, ['ADMIN', 'MANAGER']) },
  { path: '/admin/backups', element: protectedRoute(<BackupPage />, ['ADMIN']) },
  { path: '*', element: <UnknownRoute /> },
])

function App() {
  return (
    <Suspense fallback={<p role="status">Đang tải màn hình...</p>}>
      <RouterProvider router={router} />
    </Suspense>
  )
}

export default App
