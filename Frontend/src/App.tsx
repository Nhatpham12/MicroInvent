import { createBrowserRouter, Navigate, RouterProvider } from 'react-router-dom'
import CatalogPage from './features/catalog/CatalogPage'
import AuthPage from './features/auth/AuthPage'
import ReceiptPage from './features/receipts/ReceiptPage'
import ExportPage from './features/exports/ExportPage'
import SalesReturnPage from './features/sales-returns/SalesReturnPage'
import StocktakePage from './features/stocktakes/StocktakePage'
import PaymentsPage from './features/payments/PaymentsPage'
import UsersPage from './features/users/UsersPage'

const router = createBrowserRouter([
  { path: '/login', element: <AuthPage mode="login" /> },
  { path: '/forgot-password', element: <AuthPage mode="forgot" /> },
  { path: '/catalog/:kind', element: <CatalogPage /> },
  { path: '/receipts', element: <ReceiptPage mode="list" /> },
  { path: '/receipts/new', element: <ReceiptPage mode="form" /> },
  { path: '/receipts/:id/edit', element: <ReceiptPage mode="form" /> },
  { path: '/receipts/:id', element: <ReceiptPage mode="detail" /> },
  { path: '/exports', element: <ExportPage mode="list" /> },
  { path: '/exports/new', element: <ExportPage mode="form" /> },
  { path: '/exports/:id/edit', element: <ExportPage mode="form" /> },
  { path: '/exports/:id', element: <ExportPage mode="detail" /> },
  { path: '/sales-returns', element: <SalesReturnPage /> },
  { path: '/stocktakes', element: <StocktakePage /> },
  { path: '/payments', element: <PaymentsPage /> },
  { path: '/admin/users', element: <UsersPage /> },
  { path: '*', element: <Navigate to="/login" replace /> },
])

function App() {
  return <RouterProvider router={router} />
}

export default App
