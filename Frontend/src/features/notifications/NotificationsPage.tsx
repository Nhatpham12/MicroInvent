import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { AppShell } from '../../components/AppShell'
import { useNotificationStore } from './notificationStore'
import './NotificationsPage.css'

type NotificationFilter = 'ALL' | 'UNREAD'

const categoryLabels = {
  RECEIPT: 'Phiếu nhập',
  EXPORT: 'Phiếu xuất',
  TRANSFER: 'Chuyển kho',
  RENTAL: 'Thuê / mượn',
  HOLD: 'Giữ hàng',
}

const categoryIcons = {
  RECEIPT: '↓',
  EXPORT: '↑',
  TRANSFER: '⇄',
  RENTAL: '◷',
  HOLD: '◉',
}

function formatDateTime(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? '—'
    : date.toLocaleString('vi-VN', { dateStyle: 'medium', timeStyle: 'short' })
}

function NotificationsPage() {
  const [filter, setFilter] = useState<NotificationFilter>('ALL')
  const notifications = useNotificationStore((state) => state.notifications)
  const markRead = useNotificationStore((state) => state.markRead)
  const markAllRead = useNotificationStore((state) => state.markAllRead)
  const unreadCount = notifications.filter((notification) => !notification.read).length
  const visibleNotifications = useMemo(() => {
    const filtered = filter === 'UNREAD'
      ? notifications.filter((notification) => !notification.read)
      : notifications
    return [...filtered].sort((left, right) =>
      new Date(right.createdAt).getTime() - new Date(left.createdAt).getTime(),
    )
  }, [filter, notifications])

  return (
    <AppShell activePath="/notifications">
      <div className="notifications-page">
        <div className="notifications-heading">
          <div>
            <p className="notifications-breadcrumb">Trang chủ / Thông báo</p>
            <h1>Trung tâm thông báo</h1>
            <p className="notifications-subtitle">Theo dõi các việc cần chú ý từ dữ liệu mẫu.</p>
          </div>
          <span className="notifications-sample-badge"><i /> Dữ liệu mẫu</span>
        </div>

        <section aria-label="Danh sách thông báo" className="notifications-card">
          <div className="notifications-toolbar">
            <div className="notifications-tabs" role="group" aria-label="Lọc thông báo">
              <button
                aria-pressed={filter === 'ALL'}
                className={filter === 'ALL' ? 'is-active' : ''}
                onClick={() => setFilter('ALL')}
                type="button"
              >
                Tất cả <span>{notifications.length}</span>
              </button>
              <button
                aria-pressed={filter === 'UNREAD'}
                className={filter === 'UNREAD' ? 'is-active' : ''}
                onClick={() => setFilter('UNREAD')}
                type="button"
              >
                Chưa đọc <span>{unreadCount}</span>
              </button>
            </div>
            <button
              className="notifications-mark-all"
              disabled={unreadCount === 0}
              onClick={markAllRead}
              type="button"
            >
              Đánh dấu tất cả đã đọc
            </button>
          </div>

          {visibleNotifications.length ? (
            <ul className="notifications-list">
              {visibleNotifications.map((notification) => (
                <li key={notification.id}>
                  <Link
                    className={`notification-item${notification.read ? '' : ' is-unread'}`}
                    onClick={() => markRead(notification.id)}
                    to={notification.href}
                  >
                    <span className={`notification-icon notification-icon-${notification.category.toLowerCase()}`} aria-hidden="true">
                      {categoryIcons[notification.category]}
                    </span>
                    <span className="notification-copy">
                      <span className="notification-title-row">
                        <strong>{notification.title}</strong>
                        {!notification.read && <i aria-label="Chưa đọc" className="notification-unread-dot" />}
                      </span>
                      <span className="notification-message">{notification.message}</span>
                      <span className="notification-meta">
                        <span>{categoryLabels[notification.category]}</span>
                        <span aria-hidden="true">·</span>
                        <time dateTime={notification.createdAt}>{formatDateTime(notification.createdAt)}</time>
                      </span>
                    </span>
                    <span aria-hidden="true" className="notification-open">›</span>
                  </Link>
                </li>
              ))}
            </ul>
          ) : (
            <div className="notifications-empty">
              <span aria-hidden="true">✓</span>
              <strong>Không còn thông báo chưa đọc</strong>
              <p>Bạn đã xem hết các thông báo hiện có.</p>
            </div>
          )}
        </section>

        <p className="notifications-data-note">
          Thông báo chỉ là dữ liệu mẫu trong phiên trình duyệt; trạng thái đọc sẽ không được lưu sau khi tải lại trang.
          Thông báo thời gian thực và WebSocket chưa được kết nối.
        </p>
      </div>
    </AppShell>
  )
}

export default NotificationsPage
