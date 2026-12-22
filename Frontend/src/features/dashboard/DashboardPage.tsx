import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { AppShell } from '../../components/AppShell'
import { useExportStore } from '../exports/exportStore'
import { useHoldStore } from '../holds/holdStore'
import { useReceiptStore } from '../receipts/receiptStore'
import { rentalStatus, rentalStatusLabel, useRentalStore } from '../rentals/rentalStore'
import { useTransferStore } from '../transfers/transferStore'
import { useWarehouseStore } from '../warehouses/warehouseStore'
import './DashboardPage.css'

type Activity = {
  key: string
  title: string
  detail: string
  createdAt: string
  href: string
  category: string
}

function formatDateTime(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? '—'
    : date.toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })
}

function DashboardPage() {
  const [now] = useState(() => Date.now())
  const receipts = useReceiptStore((state) => state.receipts)
  const exports = useExportStore((state) => state.slips)
  const holds = useHoldStore((state) => state.holds)
  const transfers = useTransferStore((state) => state.transfers)
  const rentals = useRentalStore((state) => state.contracts)
  const warehouses = useWarehouseStore((state) => state.warehouses)

  const activeRentals = rentals.filter((contract) =>
    ['ACTIVE', 'PARTIAL_RETURNED'].includes(rentalStatus(contract)),
  )
  const overdueRentals = rentals.filter((contract) => rentalStatus(contract) === 'OVERDUE')
  const activeHolds = holds.filter((hold) =>
    hold.status === 'ACTIVE' && (!hold.expiresAt || new Date(hold.expiresAt).getTime() > now),
  )
  const activeWarehouses = warehouses.filter((warehouse) => warehouse.status === 'ACTIVE')
  const pendingReceipts = receipts.filter((receipt) => receipt.status === 'DRAFT')
  const pendingExports = exports.filter((slip) => ['PENDING', 'CONFIRMED'].includes(slip.status))
  const transfersToFollow = transfers.filter((transfer) =>
    ['PENDING', 'IN_TRANSIT', 'DISCREPANCY'].includes(transfer.status),
  )

  const activities = useMemo(() => {
    const records: Activity[] = [
      ...receipts.map((receipt) => ({
        key: `receipt-${receipt.id}`,
        title: `Phiếu nhập ${receipt.code}`,
        detail: `${receipt.supplierName || receipt.customerName || 'Nguồn nhập khác'} · ${receipt.status === 'DRAFT' ? 'Nháp' : receipt.status === 'CONFIRMED' ? 'Đã xác nhận' : 'Đã hủy'}`,
        createdAt: receipt.createdAt,
        href: `/receipts/${receipt.id}`,
        category: 'Nhập kho',
      })),
      ...exports.map((slip) => ({
        key: `export-${slip.id}`,
        title: `Phiếu xuất ${slip.code}`,
        detail: `${slip.customerName || 'Không có khách hàng'} · ${slip.status === 'PENDING' ? 'Chờ xác nhận' : slip.status === 'CONFIRMED' ? 'Đã xác nhận' : slip.status === 'EXPORTED' ? 'Đã xuất' : 'Đã hủy'}`,
        createdAt: slip.createdAt,
        href: `/exports/${slip.id}`,
        category: 'Xuất kho',
      })),
      ...transfers.map((transfer) => ({
        key: `transfer-${transfer.id}`,
        title: `Phiếu chuyển ${transfer.code}`,
        detail: transfer.reason || 'Điều chuyển giữa các kho',
        createdAt: transfer.createdAt,
        href: '/transfers',
        category: 'Chuyển kho',
      })),
      ...rentals.map((contract) => ({
        key: `rental-${contract.id}`,
        title: `Hợp đồng ${contract.code}`,
        detail: `${contract.customerName} · ${rentalStatusLabel(rentalStatus(contract))}`,
        createdAt: contract.createdAt,
        href: '/rentals',
        category: 'Thuê / mượn',
      })),
      ...holds.map((hold) => ({
        key: `hold-${hold.id}`,
        title: `Lượt giữ hàng #${hold.id}`,
        detail: `${hold.customerName || 'Chưa gắn khách hàng'} · ${hold.qty} sản phẩm`,
        createdAt: hold.createdAt,
        href: '/holds',
        category: 'Giữ hàng',
      })),
    ]
    return records
      .sort((left, right) => new Date(right.createdAt).getTime() - new Date(left.createdAt).getTime())
      .slice(0, 6)
  }, [exports, holds, receipts, rentals, transfers])

  const tasks = [
    { label: 'Phiếu nhập chờ xác nhận', count: pendingReceipts.length, href: '/receipts', tone: 'blue' },
    { label: 'Phiếu xuất cần xử lý', count: pendingExports.length, href: '/exports', tone: 'teal' },
    { label: 'Chuyển kho cần theo dõi', count: transfersToFollow.length, href: '/transfers', tone: 'amber' },
    { label: 'Hợp đồng quá hạn', count: overdueRentals.length, href: '/rentals', tone: 'red' },
  ]

  return (
    <AppShell activePath="/dashboard">
      <div className="dashboard-page">
        <div className="dashboard-heading">
          <div>
            <p className="dashboard-breadcrumb">Trang chủ</p>
            <h1>Tổng quan</h1>
            <p className="dashboard-subtitle">Tình hình hoạt động kho và các chứng từ gần đây.</p>
          </div>
          <span className="dashboard-sample-badge"><i /> Dữ liệu mẫu</span>
        </div>

        <section aria-label="Chỉ số tổng quan" className="dashboard-metrics">
          <article className="dashboard-metric">
            <div className="dashboard-metric-icon metric-icon-blue" aria-hidden="true">▧</div>
            <div><span>Kho đang hoạt động</span><strong>{activeWarehouses.length}</strong><small>trên {warehouses.length} kho</small></div>
            <Link aria-label="Mở danh mục kho" to="/warehouses">↗</Link>
          </article>
          <article className="dashboard-metric">
            <div className="dashboard-metric-icon metric-icon-teal" aria-hidden="true">↓</div>
            <div><span>Phiếu nhập chờ xử lý</span><strong>{pendingReceipts.length}</strong><small>cần xác nhận</small></div>
            <Link aria-label="Mở phiếu nhập" to="/receipts">↗</Link>
          </article>
          <article className="dashboard-metric">
            <div className="dashboard-metric-icon metric-icon-purple" aria-hidden="true">↑</div>
            <div><span>Phiếu xuất cần xử lý</span><strong>{pendingExports.length}</strong><small>chờ xác nhận hoặc xuất</small></div>
            <Link aria-label="Mở phiếu xuất" to="/exports">↗</Link>
          </article>
          <article className="dashboard-metric">
            <div className="dashboard-metric-icon metric-icon-orange" aria-hidden="true">◷</div>
            <div><span>Hợp đồng đang mở</span><strong>{activeRentals.length}</strong><small>{overdueRentals.length} hợp đồng quá hạn</small></div>
            <Link aria-label="Mở thuê và mượn" to="/rentals">↗</Link>
          </article>
        </section>

        <div className="dashboard-content-grid">
          <section aria-labelledby="dashboard-tasks-title" className="dashboard-card">
            <div className="dashboard-card-heading">
              <div><h2 id="dashboard-tasks-title">Cần chú ý</h2><p>Các mục đang chờ xử lý theo dữ liệu hiện có.</p></div>
              <span>{tasks.reduce((total, task) => total + task.count, 0)} mục</span>
            </div>
            <div className="dashboard-task-list">
              {tasks.map((task) => (
                <Link className="dashboard-task" key={task.label} to={task.href}>
                  <i className={`task-indicator task-${task.tone}`} />
                  <span>{task.label}</span>
                  <strong>{task.count}</strong>
                  <span aria-hidden="true" className="dashboard-task-arrow">›</span>
                </Link>
              ))}
            </div>
            <div className="dashboard-hold-summary">
              <span className="dashboard-hold-icon" aria-hidden="true">◉</span>
              <div><strong>{activeHolds.length} lượt giữ hàng đang hiệu lực</strong><small>Kiểm tra hạn giữ và trạng thái trước khi xử lý chứng từ.</small></div>
              <Link to="/holds">Mở danh sách</Link>
            </div>
          </section>

          <section aria-labelledby="dashboard-activity-title" className="dashboard-card">
            <div className="dashboard-card-heading">
              <div><h2 id="dashboard-activity-title">Hoạt động gần đây</h2><p>Chứng từ mới nhất trong dữ liệu mẫu.</p></div>
              <span>{activities.length} mục</span>
            </div>
            {activities.length ? (
              <ol className="dashboard-activity-list">
                {activities.map((activity) => (
                  <li key={activity.key}>
                    <span className="dashboard-activity-marker" aria-hidden="true" />
                    <div className="dashboard-activity-copy">
                      <Link to={activity.href}>{activity.title}</Link>
                      <p>{activity.detail}</p>
                      <small>{activity.category} · {formatDateTime(activity.createdAt)}</small>
                    </div>
                  </li>
                ))}
              </ol>
            ) : (
              <div className="dashboard-empty">Chưa có hoạt động để hiển thị.</div>
            )}
          </section>
        </div>

        <section aria-labelledby="dashboard-shortcuts-title" className="dashboard-shortcuts">
          <div><h2 id="dashboard-shortcuts-title">Truy cập nhanh</h2><p>Thao tác thường dùng.</p></div>
          <Link className="dashboard-shortcut" to="/receipts/new"><span aria-hidden="true">＋</span> Tạo phiếu nhập</Link>
          <Link className="dashboard-shortcut" to="/exports/new"><span aria-hidden="true">＋</span> Tạo phiếu xuất</Link>
          <Link className="dashboard-shortcut" to="/transfers"><span aria-hidden="true">⇄</span> Chuyển kho</Link>
          <Link className="dashboard-shortcut" to="/stocktakes"><span aria-hidden="true">☷</span> Kiểm kê</Link>
        </section>

        <p className="dashboard-data-note">
          Đây là tổng quan từ dữ liệu mẫu. Tồn kho thực, doanh thu và số liệu tài chính chưa được lấy từ API nên chưa hiển thị tại đây.
        </p>
      </div>
    </AppShell>
  )
}

export default DashboardPage
