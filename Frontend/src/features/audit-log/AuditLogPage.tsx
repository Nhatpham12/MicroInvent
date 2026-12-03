import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { AppShell } from '../../components/AppShell'
import { useExportStore } from '../exports/exportStore'
import { useHoldStore } from '../holds/holdStore'
import { usePaymentStore } from '../payments/paymentStore'
import { useReceiptStore } from '../receipts/receiptStore'
import { useRentalStore } from '../rentals/rentalStore'
import { useSalesReturnStore } from '../sales-returns/salesReturnStore'
import { useTransferStore } from '../transfers/transferStore'
import { useWarehouseStore } from '../warehouses/warehouseStore'
import './AuditLogPage.css'

type Activity = {
  id: string
  createdAt: string
  actor: string
  action: string
  module: string
  reference: string
  detail: string
  warehouse: string
  href: string
}

const moduleOptions = ['Phiếu nhập', 'Phiếu xuất', 'Chuyển kho', 'Thuê / mượn', 'Đổi / trả', 'Thanh toán', 'Giữ hàng']

function formatDateTime(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? '—'
    : date.toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })
}

function event(
  id: string,
  createdAt: string | null,
  actor: string,
  action: string,
  module: string,
  reference: string,
  detail: string,
  warehouse: string,
  href: string,
): Activity | null {
  if (!createdAt || Number.isNaN(new Date(createdAt).getTime())) return null
  return {
    id,
    createdAt,
    actor: actor || '—',
    action,
    module,
    reference,
    detail,
    warehouse: warehouse || '—',
    href,
  }
}

function AuditLogPage() {
  const [query, setQuery] = useState('')
  const [moduleFilter, setModuleFilter] = useState('')
  const [actorFilter, setActorFilter] = useState('')
  const [fromDate, setFromDate] = useState('')
  const [toDate, setToDate] = useState('')

  const receipts = useReceiptStore((state) => state.receipts)
  const exports = useExportStore((state) => state.slips)
  const transfers = useTransferStore((state) => state.transfers)
  const rentals = useRentalStore((state) => state.contracts)
  const rentalReturns = useRentalStore((state) => state.returns)
  const holds = useHoldStore((state) => state.holds)
  const salesReturns = useSalesReturnStore((state) => state.returns)
  const payments = usePaymentStore((state) => state.payments)
  const warehouses = useWarehouseStore((state) => state.warehouses)

  const activities = useMemo(() => {
    const warehouseCode = (id: number) => warehouses.find((warehouse) => warehouse.id === id)?.code ?? '—'
    const records: Activity[] = []
    const add = (record: Activity | null) => {
      if (record) records.push(record)
    }

    for (const receipt of receipts) {
      add(event(`receipt-${receipt.id}-create`, receipt.createdAt, '', 'Tạo phiếu', 'Phiếu nhập',
        receipt.code, receipt.supplierName || receipt.customerName || 'Nguồn nhập khác',
        receipt.warehouseCode, `/receipts/${receipt.id}`))
      add(event(`receipt-${receipt.id}-confirm`, receipt.confirmedAt, '', 'Xác nhận phiếu', 'Phiếu nhập',
        receipt.code, receipt.supplierName || receipt.customerName || 'Nguồn nhập khác',
        receipt.warehouseCode, `/receipts/${receipt.id}`))
      add(event(`receipt-${receipt.id}-cancel`, receipt.cancelledAt, '', 'Hủy phiếu', 'Phiếu nhập',
        receipt.code, receipt.supplierName || receipt.customerName || 'Nguồn nhập khác',
        receipt.warehouseCode, `/receipts/${receipt.id}`))
    }

    for (const slip of exports) {
      add(event(`export-${slip.id}-create`, slip.createdAt, slip.createdBy, 'Tạo phiếu', 'Phiếu xuất',
        slip.code, slip.customerName || 'Không có khách hàng', slip.warehouseCode, `/exports/${slip.id}`))
      add(event(`export-${slip.id}-confirm`, slip.confirmedAt, slip.confirmedBy, 'Xác nhận phiếu', 'Phiếu xuất',
        slip.code, slip.customerName || 'Không có khách hàng', slip.warehouseCode, `/exports/${slip.id}`))
      add(event(`export-${slip.id}-export`, slip.exportedAt, slip.exportedBy, 'Xuất kho', 'Phiếu xuất',
        slip.code, slip.customerName || 'Không có khách hàng', slip.warehouseCode, `/exports/${slip.id}`))
      add(event(`export-${slip.id}-cancel`, slip.cancelledAt, '', 'Hủy phiếu', 'Phiếu xuất',
        slip.code, slip.customerName || 'Không có khách hàng', slip.warehouseCode, `/exports/${slip.id}`))
    }

    for (const transfer of transfers) {
      const source = warehouseCode(transfer.fromWarehouseId)
      const destination = warehouseCode(transfer.toWarehouseId)
      add(event(`transfer-${transfer.id}-create`, transfer.createdAt, transfer.createdBy, 'Tạo phiếu', 'Chuyển kho',
        transfer.code, `${source} → ${destination}`, `${source} → ${destination}`, '/transfers'))
      add(event(`transfer-${transfer.id}-ship`, transfer.shippedAt, transfer.shippedBy, 'Xuất chuyển', 'Chuyển kho',
        transfer.code, `${source} → ${destination}`, `${source} → ${destination}`, '/transfers'))
      add(event(`transfer-${transfer.id}-receive`, transfer.receivedAt, transfer.receivedBy, 'Nhận hàng', 'Chuyển kho',
        transfer.code, transfer.status === 'DISCREPANCY' ? 'Đã nhận, có sai lệch' : `${source} → ${destination}`,
        `${source} → ${destination}`, '/transfers'))
    }

    for (const contract of rentals) {
      add(event(`rental-${contract.id}-create`, contract.createdAt, contract.createdBy, 'Tạo hợp đồng', 'Thuê / mượn',
        contract.code, contract.customerName, warehouseCode(contract.warehouseId), '/rentals'))
    }
    for (const rentalReturn of rentalReturns) {
      const contract = rentals.find((item) => item.id === rentalReturn.contractId)
      add(event(`rental-return-${rentalReturn.id}`, rentalReturn.createdAt, rentalReturn.receivedBy, 'Nhận trả', 'Thuê / mượn',
        rentalReturn.code, contract ? `Hợp đồng ${contract.code}` : 'Hợp đồng thuê / mượn',
        warehouseCode(rentalReturn.returnWarehouseId), '/rentals'))
    }

    for (const record of salesReturns) {
      add(event(`sales-return-${record.id}`, record.createdAt, record.createdBy, 'Tạo phiếu đổi / trả', 'Đổi / trả',
        record.code, record.reason || 'Không có ghi chú', warehouseCode(record.returnWarehouseId), '/sales-returns'))
    }
    for (const payment of payments) {
      add(event(`payment-${payment.id}`, payment.createdAt, payment.createdBy, 'Ghi nhận thanh toán', 'Thanh toán',
        payment.code, `Chứng từ ${payment.refCode}`, '—', '/payments'))
    }
    for (const hold of holds) {
      add(event(`hold-${hold.id}`, hold.createdAt, hold.heldByName, 'Giữ hàng', 'Giữ hàng',
        `#${hold.id}`, `${hold.customerName || 'Chưa gắn khách hàng'} · ${hold.qty} sản phẩm`,
        warehouseCode(hold.warehouseId), '/holds'))
    }

    return records.sort((left, right) =>
      new Date(right.createdAt).getTime() - new Date(left.createdAt).getTime(),
    )
  }, [exports, holds, payments, receipts, rentalReturns, rentals, salesReturns, transfers, warehouses])

  const rangeInvalid = Boolean(fromDate && toDate && fromDate > toDate)
  const actors = useMemo(() => [...new Set(activities.map((activity) => activity.actor))]
    .sort((left, right) => left.localeCompare(right, 'vi')), [activities])
  const visibleActivities = useMemo(() => {
    const needle = query.trim().toLocaleLowerCase('vi')
    return activities.filter((activity) => {
      const date = activity.createdAt.slice(0, 10)
      return (!moduleFilter || activity.module === moduleFilter) &&
        (!actorFilter || activity.actor === actorFilter) &&
        (!fromDate || date >= fromDate) &&
        (!toDate || date <= toDate) &&
        (!needle || `${activity.actor} ${activity.action} ${activity.module} ${activity.reference} ${activity.detail} ${activity.warehouse}`
          .toLocaleLowerCase('vi').includes(needle))
    })
  }, [activities, actorFilter, fromDate, moduleFilter, query, toDate])

  const uniqueActors = new Set(visibleActivities
    .map((activity) => activity.actor)
    .filter((actor) => actor !== '—')).size
  const uniqueModules = new Set(visibleActivities.map((activity) => activity.module)).size

  function clearFilters() {
    setQuery('')
    setModuleFilter('')
    setActorFilter('')
    setFromDate('')
    setToDate('')
  }

  return (
    <AppShell activePath="/audit-log">
      <div className="audit-log-page">
        <div className="audit-log-heading">
          <div>
            <p className="audit-log-breadcrumb">Trang chủ / Nhật ký thao tác</p>
            <h1>Nhật ký thao tác</h1>
            <p className="audit-log-subtitle">Hoạt động mẫu được tổng hợp từ các chứng từ hiện có.</p>
          </div>
          <span className="audit-log-sample-badge">Bản mẫu · chưa phải audit đầy đủ</span>
        </div>

        <section aria-label="Tổng quan nhật ký" className="audit-log-summary">
          <article><span>Bản ghi phù hợp</span><strong>{visibleActivities.length}</strong><small>theo bộ lọc hiện tại</small></article>
          <article><span>Người thực hiện có dữ liệu</span><strong>{uniqueActors}</strong><small>một số store không lưu người thao tác</small></article>
          <article><span>Phân hệ</span><strong>{uniqueModules}</strong><small>từ các store mẫu</small></article>
        </section>

        <section aria-label="Bộ lọc nhật ký" className="audit-log-filters">
          <label className="audit-log-search">
            <span aria-hidden="true">⌕</span>
            <input
              aria-label="Tìm trong nhật ký"
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Tìm người, thao tác, mã chứng từ…"
              value={query}
            />
          </label>
          <label>
            <span>Phân hệ</span>
            <select onChange={(event) => setModuleFilter(event.target.value)} value={moduleFilter}>
              <option value="">Tất cả phân hệ</option>
              {moduleOptions.map((module) => <option key={module} value={module}>{module}</option>)}
            </select>
          </label>
          <label>
            <span>Người thực hiện</span>
            <select onChange={(event) => setActorFilter(event.target.value)} value={actorFilter}>
              <option value="">Tất cả người dùng</option>
              {actors.map((actor) => <option key={actor} value={actor}>{actor === '—' ? 'Không có dữ liệu' : actor}</option>)}
            </select>
          </label>
          <label>
            <span>Từ ngày</span>
            <input onChange={(event) => setFromDate(event.target.value)} type="date" value={fromDate} />
          </label>
          <label>
            <span>Đến ngày</span>
            <input onChange={(event) => setToDate(event.target.value)} type="date" value={toDate} />
          </label>
          <button className="audit-log-clear" onClick={clearFilters} type="button">Xóa lọc</button>
        </section>

        {rangeInvalid && <p className="audit-log-error" role="alert">Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.</p>}

        <section aria-label="Các bản ghi thao tác" className="audit-log-card">
          <div className="audit-log-table-scroll">
            <table className="audit-log-table">
              <thead>
                <tr><th>Thời gian</th><th>Người thực hiện</th><th>Thao tác</th><th>Phân hệ</th><th>Mã tham chiếu</th><th>Kho</th><th>Chi tiết</th></tr>
              </thead>
              <tbody>
                {visibleActivities.map((activity) => (
                  <tr key={activity.id}>
                    <td>{formatDateTime(activity.createdAt)}</td>
                    <td>{activity.actor === '—' ? 'Không có dữ liệu' : activity.actor}</td>
                    <td><span className="audit-log-action">{activity.action}</span></td>
                    <td>{activity.module}</td>
                    <td><Link to={activity.href}>{activity.reference}</Link></td>
                    <td>{activity.warehouse}</td>
                    <td className="audit-log-detail">{activity.detail}</td>
                  </tr>
                ))}
                {!visibleActivities.length && (
                  <tr><td className="audit-log-empty" colSpan={7}>Không có bản ghi khớp với bộ lọc.</td></tr>
                )}
              </tbody>
            </table>
          </div>
        </section>

        <p className="audit-log-note">
          Backend có bảng lưu audit nhưng chưa có API đọc nhật ký trong hợp đồng hiện tại. Bản này suy ra một phần hoạt động từ dữ liệu mẫu; không có ảnh chụp trước/sau, IP, hoặc bảo đảm đầy đủ và bất biến như audit log thật.
        </p>
      </div>
    </AppShell>
  )
}

export default AuditLogPage
