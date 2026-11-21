import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import { NavLink } from 'react-router-dom'
import { fetchUnreadCount } from '../api/auth'
import { useAuthStore } from '../features/auth/authStore'
import './AppShell.css'

const navigation = [
  { label: 'Dashboard', icon: '▦', to: '/dashboard', enabled: false },
  { label: 'Sản phẩm', icon: '□', to: '/catalog/products', enabled: true },
  { label: 'Nhóm sản phẩm', icon: '▤', to: '/catalog/groups', enabled: true },
  { label: 'Nhà cung cấp', icon: '⌂', to: '/catalog/suppliers', enabled: true },
  { label: 'Khách hàng', icon: '♙', to: '/catalog/customers', enabled: true },
  { label: 'Danh mục kho', icon: '▧', to: '/warehouses', enabled: false },
  { label: 'Phiếu nhập', icon: '↓', to: '/receipts', enabled: false },
  { label: 'Phiếu xuất', icon: '↑', to: '/exports', enabled: false },
  { label: 'Chuyển kho', icon: '⇄', to: '/transfers', enabled: false },
  { label: 'Thuê / mượn', icon: '◷', to: '/rentals', enabled: false },
  { label: 'Kiểm kê', icon: '☷', to: '/stocktakes', enabled: false },
  { label: 'Báo cáo', icon: '▥', to: '/reports', enabled: false },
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
  const user = useAuthStore((state) => state.user)
  const logout = useAuthStore((state) => state.logout)
  const [unread, setUnread] = useState(0)

  // Số cảnh báo chưa đọc cho chấm đỏ ở chuông; lỗi thì coi như 0 (không làm hỏng màn chính).
  useEffect(() => {
    fetchUnreadCount().then(setUnread).catch(() => setUnread(0))
  }, [activePath])

  const displayName = user?.fullName || user?.username || ''
  const warehouse = user?.defaultWarehouse?.name ?? (user?.allWarehouses ? 'Tất cả kho' : 'Chưa chọn')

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
          <button
            aria-label={unread > 0 ? `Thông báo, ${unread} chưa đọc` : 'Thông báo'}
            className="header-icon-button"
            type="button"
          >
            ♧
            {unread > 0 && <span className="notification-dot" />}
          </button>
          <span className="header-divider" />
          <span className="profile-button">
            <span className="profile-avatar" aria-hidden="true">{initials(displayName)}</span>
            <span className="profile-name">{displayName}</span>
          </span>
          <button className="text-action logout-button" onClick={() => void logout()} type="button">
            Đăng xuất
          </button>
        </div>
      </header>

      <aside className="app-sidebar" aria-label="Điều hướng chính">
        <nav className="sidebar-nav">
          {navigation.map((item) => {
            const active = activePath === item.to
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
