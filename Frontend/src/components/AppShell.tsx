import { NavLink, useNavigate } from 'react-router-dom'
import type { ReactNode } from 'react'
import { hasMockRole } from '../features/auth/mockAuth'
import { useAuthStore } from '../features/auth/authStore'
import { useNotificationStore } from '../features/notifications/notificationStore'
import './AppShell.css'

const navigation = [
  { label: 'Dashboard', icon: '▦', to: '/dashboard', enabled: true },
  { label: 'Sản phẩm', icon: '□', to: '/catalog/products', enabled: true },
  { label: 'Nhóm sản phẩm', icon: '▤', to: '/catalog/groups', enabled: true },
  { label: 'Nhà cung cấp', icon: '⌂', to: '/catalog/suppliers', enabled: true },
  { label: 'Khách hàng', icon: '♙', to: '/catalog/customers', enabled: true },
  { label: 'Danh mục kho', icon: '▧', to: '/warehouses', enabled: true },
  { label: 'Phiếu nhập', icon: '↓', to: '/receipts', enabled: true },
  { label: 'Phiếu xuất', icon: '↑', to: '/exports', enabled: true },
  { label: 'Giữ hàng', icon: '◉', to: '/holds', enabled: true },
  { label: 'Chuyển kho', icon: '⇄', to: '/transfers', enabled: true },
  { label: 'Thuê / mượn', icon: '◷', to: '/rentals', enabled: true },
  { label: 'Đổi / trả hàng', icon: '↔', to: '/sales-returns', enabled: true },
  { label: 'Kiểm kê', icon: '☷', to: '/stocktakes', enabled: true },
  { label: 'Thanh toán & công nợ', icon: '₫', to: '/payments', enabled: true, roles: ['ADMIN', 'MANAGER', 'ACCOUNTANT'] },
  { label: 'Báo cáo', icon: '▥', to: '/reports', enabled: true },
  { label: 'Bảo hành', icon: '◉', to: '/warranties', enabled: true },
  { label: 'Cấu hình', icon: '⚙', to: '/settings', enabled: true, roles: ['ADMIN', 'MANAGER'] },
  { label: 'Người dùng & quyền', icon: '♙', to: '/admin/users', enabled: true, roles: ['ADMIN'] },
  { label: 'Nhật ký thao tác', icon: '☰', to: '/admin/audit-logs', enabled: true, roles: ['ADMIN', 'MANAGER'] },
  { label: 'Sao lưu dữ liệu', icon: '⛁', to: '/admin/backups', enabled: true, roles: ['ADMIN'] },
]

type AppShellProps = {
  activePath: string
  children: ReactNode
}

function initials(name: string) {
  const words = name.trim().split(/\s+/).filter(Boolean)
  return (words.length > 1 ? words[0]![0]! + words[words.length - 1]![0]! : (words[0] ?? '?').slice(0, 2)).toLocaleUpperCase('vi')
}

export function AppShell({ activePath, children }: AppShellProps) {
  const navigate = useNavigate()
  const user = useAuthStore((state) => state.user)
  const logout = useAuthStore((state) => state.logout)
  const displayName = user?.fullName || user?.username || ''
  const warehouse = user?.defaultWarehouse?.code ?? (user?.allWarehouses ? 'Tất cả kho' : 'Chưa chọn')
  const unreadCount = useNotificationStore((state) =>
    state.notifications.filter((notification) => !notification.read).length,
  )
  const visibleNavigation = navigation.filter((item) => !item.roles || hasMockRole(item.roles))

  return (
    <div className="app-shell">
      <header className="app-header">
        <NavLink className="header-brand" to="/catalog/products">
          <span className="header-brand-mark" aria-hidden="true">
            MI
          </span>
          <span>MicroInvent</span>
        </NavLink>
        <div className="header-right">
          <span className="mock-indicator">
            <span />
            Dữ liệu mẫu
          </span>
          <NavLink
            aria-label={`Thông báo${unreadCount ? `, ${unreadCount} chưa đọc` : ''}`}
            className="header-icon-button"
            to="/notifications"
          >
            ♧
            {unreadCount > 0 && <span className="notification-count">{unreadCount}</span>}
          </NavLink>
          <span className="header-divider" />
          <button className="profile-button" type="button">
            <span className="profile-avatar" aria-hidden="true">{initials(displayName)}</span>
            <span className="profile-name">{displayName}</span>
            <span className="profile-chevron">⌄</span>
          </button>
          <button className="logout-button" onClick={async () => {
            await logout()
            navigate('/login', { replace: true })
          }} type="button">Đăng xuất</button>
        </div>
      </header>

      <aside className="app-sidebar" aria-label="Điều hướng chính">
        <nav className="sidebar-nav">
          {visibleNavigation.map((item) => {
            const active = activePath === item.to || activePath.startsWith(`${item.to}/`)
            const content = (
              <>
                <span className="sidebar-icon" aria-hidden="true">
                  {item.icon}
                </span>
                <span className="sidebar-label">{item.label}</span>
              </>
            )
            return item.enabled ? (
              <NavLink
                aria-current={active ? 'page' : undefined}
                className={`sidebar-link${active ? ' is-active' : ''}`}
                key={item.to}
                to={item.to}
                title={item.label}
              >
                {content}
              </NavLink>
            ) : (
              <span aria-disabled="true" className="sidebar-link is-disabled" key={item.to} title="Chưa triển khai">
                {content}
              </span>
            )
          })}
        </nav>
        <div className="sidebar-footer">
          <span className="sidebar-footer-dot" />
          <span>Kho mặc định: {warehouse}</span>
        </div>
      </aside>

      <main className="app-main">{children}</main>
    </div>
  )
}
