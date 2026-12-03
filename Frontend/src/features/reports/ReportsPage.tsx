import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { AppShell } from '../../components/AppShell'
import { useCatalogStore } from '../catalog/catalogStore'
import type { CatalogRow } from '../catalog/catalogData'
import { useExportStore } from '../exports/exportStore'
import { useReceiptStore } from '../receipts/receiptStore'
import { rentalStatus, rentalStatusLabel, rentalRemainingQty, useRentalStore } from '../rentals/rentalStore'
import { transferStatusLabel, useTransferStore } from '../transfers/transferStore'
import { useWarehouseStore } from '../warehouses/warehouseStore'
import './ReportsPage.css'

type ReportType = 'FLOW' | 'RENTALS' | 'TRANSFERS' | 'STOCK'

type FlowRow = {
  key: string
  code: string
  type: string
  partner: string
  warehouseId: number
  createdAt: string
  amount: number
  status: string
  href: string
}

const reportOptions: { id: ReportType; label: string }[] = [
  { id: 'FLOW', label: 'Nhập / xuất' },
  { id: 'RENTALS', label: 'Thuê / mượn' },
  { id: 'TRANSFERS', label: 'Chuyển kho' },
  { id: 'STOCK', label: 'Tồn kho mẫu' },
]

const money = (value: number) => `${value.toLocaleString('vi-VN')} đ`

function formatDate(value: string) {
  const date = new Date(`${value.slice(0, 10)}T00:00:00`)
  return Number.isNaN(date.getTime()) ? '—' : date.toLocaleDateString('vi-VN')
}

function formatDateTime(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? '—'
    : date.toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })
}

function filterByPeriod(value: string, fromDate: string, toDate: string) {
  const date = value.slice(0, 10)
  return (!fromDate || date >= fromDate) && (!toDate || date <= toDate)
}

function stockValue(row: CatalogRow, key: 'stockAvailable' | 'minStock') {
  return Number(row[key] ?? 0)
}

function ReportsPage() {
  const [reportType, setReportType] = useState<ReportType>('FLOW')
  const [fromDate, setFromDate] = useState('')
  const [toDate, setToDate] = useState('')
  const [warehouseId, setWarehouseId] = useState('')

  const receipts = useReceiptStore((state) => state.receipts)
  const exports = useExportStore((state) => state.slips)
  const rentals = useRentalStore((state) => state.contracts)
  const transfers = useTransferStore((state) => state.transfers)
  const warehouses = useWarehouseStore((state) => state.warehouses)
  const products = useCatalogStore((state) => state.rowsByKind.products)

  const rangeInvalid = Boolean(fromDate && toDate && fromDate > toDate)
  const selectedWarehouseId = warehouseId ? Number(warehouseId) : null
  const warehouseName = (id: number) => warehouses.find((warehouse) => warehouse.id === id)?.name ?? 'Kho không xác định'
  const warehouseCode = (id: number) => warehouses.find((warehouse) => warehouse.id === id)?.code ?? '—'

  const flowRows = useMemo(() => {
    const receiptRows: FlowRow[] = receipts
      .filter((receipt) => receipt.status !== 'CANCELLED' &&
        filterByPeriod(receipt.createdAt, fromDate, toDate) &&
        (selectedWarehouseId === null || receipt.warehouseId === selectedWarehouseId))
      .map((receipt) => ({
        key: `receipt-${receipt.id}`,
        code: receipt.code,
        type: 'Phiếu nhập',
        partner: receipt.supplierName || receipt.customerName || 'Nguồn nhập khác',
        warehouseId: receipt.warehouseId,
        createdAt: receipt.createdAt,
        amount: receipt.totalAmount,
        status: receipt.status === 'DRAFT' ? 'Nháp' : 'Đã xác nhận',
        href: `/receipts/${receipt.id}`,
      }))
    const exportRows: FlowRow[] = exports
      .filter((slip) => slip.status !== 'CANCELLED' &&
        filterByPeriod(slip.createdAt, fromDate, toDate) &&
        (selectedWarehouseId === null || slip.warehouseId === selectedWarehouseId))
      .map((slip) => ({
        key: `export-${slip.id}`,
        code: slip.code,
        type: 'Phiếu xuất',
        partner: slip.customerName || 'Không có khách hàng',
        warehouseId: slip.warehouseId,
        createdAt: slip.createdAt,
        amount: slip.totalAmount,
        status: slip.status === 'PENDING' ? 'Chờ xác nhận' : slip.status === 'CONFIRMED' ? 'Đã xác nhận' : 'Đã xuất',
        href: `/exports/${slip.id}`,
      }))

    return [...receiptRows, ...exportRows]
      .sort((left, right) => new Date(right.createdAt).getTime() - new Date(left.createdAt).getTime())
  }, [exports, fromDate, receipts, selectedWarehouseId, toDate])

  const dailyFlow = useMemo(() => {
    const totals = new Map<string, { receipts: number; exports: number; amount: number }>()
    for (const row of flowRows) {
      const date = row.createdAt.slice(0, 10)
      const current = totals.get(date) ?? { receipts: 0, exports: 0, amount: 0 }
      if (row.type === 'Phiếu nhập') current.receipts += 1
      else current.exports += 1
      current.amount += row.amount
      totals.set(date, current)
    }
    return [...totals.entries()]
      .sort(([left], [right]) => left.localeCompare(right))
      .slice(-7)
  }, [flowRows])

  const filteredRentals = useMemo(() => rentals.filter((contract) =>
    filterByPeriod(contract.createdAt, fromDate, toDate) &&
    (selectedWarehouseId === null || contract.warehouseId === selectedWarehouseId),
  ), [fromDate, rentals, selectedWarehouseId, toDate])

  const filteredTransfers = useMemo(() => transfers.filter((transfer) =>
    filterByPeriod(transfer.createdAt, fromDate, toDate) &&
    (selectedWarehouseId === null ||
      transfer.fromWarehouseId === selectedWarehouseId ||
      transfer.toWarehouseId === selectedWarehouseId),
  ), [fromDate, selectedWarehouseId, toDate, transfers])

  const inventoryRows = useMemo(() => products.map((product) => ({
    product,
    stock: stockValue(product, 'stockAvailable'),
    minimum: stockValue(product, 'minStock'),
  })).sort((left, right) => left.stock - right.stock), [products])

  const receiptRows = flowRows.filter((row) => row.type === 'Phiếu nhập')
  const exportRows = flowRows.filter((row) => row.type === 'Phiếu xuất')
  const openRentals = filteredRentals.filter((contract) =>
    !['RETURNED', 'CANCELLED'].includes(rentalStatus(contract)),
  )
  const overdueRentals = filteredRentals.filter((contract) => rentalStatus(contract) === 'OVERDUE')
  const lowStockCount = inventoryRows.filter((row) => row.stock <= row.minimum).length
  const maximumDailyAmount = Math.max(1, ...dailyFlow.map(([, totals]) => totals.amount))

  function clearFilters() {
    setFromDate('')
    setToDate('')
    setWarehouseId('')
  }

  return (
    <AppShell activePath="/reports">
      <div className="reports-page">
        <div className="reports-heading">
          <div>
            <p className="reports-breadcrumb">Trang chủ / Báo cáo</p>
            <h1>Báo cáo</h1>
            <p className="reports-subtitle">Tổng hợp chứng từ và hoạt động từ dữ liệu mẫu.</p>
          </div>
          <span className="reports-sample-badge"><i /> Dữ liệu mẫu</span>
        </div>

        <nav aria-label="Loại báo cáo" className="reports-tabs">
          {reportOptions.map((option) => (
            <button
              aria-current={reportType === option.id ? 'page' : undefined}
              className={reportType === option.id ? 'is-active' : ''}
              key={option.id}
              onClick={() => setReportType(option.id)}
              type="button"
            >
              {option.label}
            </button>
          ))}
        </nav>

        <section aria-label="Bộ lọc báo cáo" className="reports-filter-card">
          <label>
            <span>Từ ngày</span>
            <input disabled={reportType === 'STOCK'} onChange={(event) => setFromDate(event.target.value)} type="date" value={fromDate} />
          </label>
          <label>
            <span>Đến ngày</span>
            <input disabled={reportType === 'STOCK'} onChange={(event) => setToDate(event.target.value)} type="date" value={toDate} />
          </label>
          <label>
            <span>Kho</span>
            <select
              disabled={reportType === 'STOCK'}
              onChange={(event) => setWarehouseId(event.target.value)}
              value={warehouseId}
            >
              <option value="">Tất cả kho</option>
              {warehouses.map((warehouse) => (
                <option key={warehouse.id} value={warehouse.id}>{warehouse.code} — {warehouse.name}</option>
              ))}
            </select>
          </label>
          <button className="reports-clear-button" onClick={clearFilters} type="button">Xóa lọc</button>
        </section>

        {rangeInvalid && <p className="reports-error" role="alert">Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.</p>}

        {reportType === 'FLOW' && (
          <div className="reports-section">
            <section aria-label="Tổng quan nhập xuất" className="reports-summary-grid">
              <article><span>Số phiếu nhập</span><strong>{receiptRows.length}</strong><small>trong kỳ đã chọn</small></article>
              <article><span>Giá trị phiếu nhập</span><strong>{money(receiptRows.reduce((sum, row) => sum + row.amount, 0))}</strong><small>giá trị chứng từ mẫu</small></article>
              <article><span>Số phiếu xuất</span><strong>{exportRows.length}</strong><small>trong kỳ đã chọn</small></article>
              <article><span>Giá trị phiếu xuất</span><strong>{money(exportRows.reduce((sum, row) => sum + row.amount, 0))}</strong><small>không phải doanh thu ghi nhận</small></article>
            </section>

            <section aria-labelledby="reports-flow-chart-title" className="reports-card">
              <div className="reports-card-heading">
                <div><h2 id="reports-flow-chart-title">Giá trị chứng từ theo ngày</h2><p>Tối đa 7 ngày có dữ liệu gần nhất trong bộ lọc.</p></div>
              </div>
              {dailyFlow.length ? (
                <div className="reports-chart">
                  {dailyFlow.map(([date, totals]) => (
                    <div className="reports-chart-row" key={date}>
                      <time>{formatDate(date)}</time>
                      <div className="reports-chart-track">
                        <i style={{ width: `${Math.max(3, (totals.amount / maximumDailyAmount) * 100)}%` }} />
                      </div>
                      <strong>{money(totals.amount)}</strong>
                      <small>{totals.receipts} nhập · {totals.exports} xuất</small>
                    </div>
                  ))}
                </div>
              ) : <div className="reports-empty">Không có chứng từ trong khoảng lọc này.</div>}
            </section>

            <section aria-labelledby="reports-flow-table-title" className="reports-card">
              <div className="reports-card-heading">
                <div><h2 id="reports-flow-table-title">Chi tiết chứng từ</h2><p>{flowRows.length} chứng từ, không bao gồm phiếu đã hủy.</p></div>
              </div>
              <div className="reports-table-scroll">
                <table className="reports-table">
                  <thead><tr><th>Ngày tạo</th><th>Mã phiếu</th><th>Loại</th><th>Đối tác</th><th>Kho</th><th>Giá trị</th><th>Trạng thái</th></tr></thead>
                  <tbody>
                    {flowRows.map((row) => (
                      <tr key={row.key}>
                        <td>{formatDateTime(row.createdAt)}</td>
                        <td><Link to={row.href}>{row.code}</Link></td>
                        <td>{row.type}</td>
                        <td>{row.partner}</td>
                        <td>{warehouseCode(row.warehouseId)}</td>
                        <td>{money(row.amount)}</td>
                        <td><span className="reports-status">{row.status}</span></td>
                      </tr>
                    ))}
                    {!flowRows.length && <tr><td className="reports-table-empty" colSpan={7}>Không có chứng từ trong khoảng lọc này.</td></tr>}
                  </tbody>
                </table>
              </div>
            </section>
          </div>
        )}

        {reportType === 'RENTALS' && (
          <div className="reports-section">
            <section aria-label="Tổng quan thuê mượn" className="reports-summary-grid reports-summary-grid-three">
              <article><span>Hợp đồng trong kỳ</span><strong>{filteredRentals.length}</strong><small>theo ngày tạo</small></article>
              <article><span>Đang mở</span><strong>{openRentals.length}</strong><small>còn hàng chưa trả</small></article>
              <article><span>Quá hạn</span><strong>{overdueRentals.length}</strong><small>theo hạn trả hiện tại</small></article>
            </section>
            <section aria-labelledby="reports-rental-table-title" className="reports-card">
              <div className="reports-card-heading"><div><h2 id="reports-rental-table-title">Hợp đồng thuê / mượn</h2><p>Tiền cọc, tiền thuê và phí phạt chưa tổng hợp vì chính sách hạch toán chưa chốt.</p></div></div>
              <div className="reports-table-scroll">
                <table className="reports-table">
                  <thead><tr><th>Mã hợp đồng</th><th>Khách hàng</th><th>Kho</th><th>Ngày tạo</th><th>Hạn trả</th><th>Còn giữ</th><th>Trạng thái</th></tr></thead>
                  <tbody>
                    {filteredRentals.map((contract) => (
                      <tr key={contract.id}>
                        <td><Link to="/rentals">{contract.code}</Link></td>
                        <td>{contract.customerName}</td>
                        <td>{warehouseCode(contract.warehouseId)}</td>
                        <td>{formatDateTime(contract.createdAt)}</td>
                        <td>{formatDate(contract.dueDate)}</td>
                        <td>{contract.items.reduce((sum, item) => sum + rentalRemainingQty(item), 0)}</td>
                        <td><span className="reports-status">{rentalStatusLabel(rentalStatus(contract))}</span></td>
                      </tr>
                    ))}
                    {!filteredRentals.length && <tr><td className="reports-table-empty" colSpan={7}>Không có hợp đồng trong khoảng lọc này.</td></tr>}
                  </tbody>
                </table>
              </div>
            </section>
          </div>
        )}

        {reportType === 'TRANSFERS' && (
          <div className="reports-section">
            <section aria-label="Tổng quan chuyển kho" className="reports-summary-grid reports-summary-grid-three">
              <article><span>Phiếu trong kỳ</span><strong>{filteredTransfers.length}</strong><small>theo ngày tạo</small></article>
              <article><span>Đang vận chuyển</span><strong>{filteredTransfers.filter((transfer) => transfer.status === 'IN_TRANSIT').length}</strong><small>chưa nhận tại kho đích</small></article>
              <article><span>Có sai lệch</span><strong>{filteredTransfers.filter((transfer) => transfer.status === 'DISCREPANCY').length}</strong><small>cần đối soát</small></article>
            </section>
            <section aria-labelledby="reports-transfer-table-title" className="reports-card">
              <div className="reports-card-heading"><div><h2 id="reports-transfer-table-title">Chi tiết chuyển kho</h2><p>Bộ lọc kho áp dụng cho cả kho nguồn và kho đích.</p></div></div>
              <div className="reports-table-scroll">
                <table className="reports-table">
                  <thead><tr><th>Mã phiếu</th><th>Ngày tạo</th><th>Kho nguồn</th><th>Kho đích</th><th>Số dòng</th><th>Trạng thái</th></tr></thead>
                  <tbody>
                    {filteredTransfers.map((transfer) => (
                      <tr key={transfer.id}>
                        <td><Link to="/transfers">{transfer.code}</Link></td>
                        <td>{formatDateTime(transfer.createdAt)}</td>
                        <td>{warehouseName(transfer.fromWarehouseId)}</td>
                        <td>{warehouseName(transfer.toWarehouseId)}</td>
                        <td>{transfer.lines.length}</td>
                        <td><span className="reports-status">{transferStatusLabel(transfer.status)}</span></td>
                      </tr>
                    ))}
                    {!filteredTransfers.length && <tr><td className="reports-table-empty" colSpan={6}>Không có phiếu chuyển trong khoảng lọc này.</td></tr>}
                  </tbody>
                </table>
              </div>
            </section>
          </div>
        )}

        {reportType === 'STOCK' && (
          <div className="reports-section">
            <section aria-label="Tổng quan tồn kho mẫu" className="reports-summary-grid reports-summary-grid-three">
              <article><span>Sản phẩm</span><strong>{inventoryRows.length}</strong><small>trong danh mục mẫu</small></article>
              <article><span>Tổng tồn mẫu</span><strong>{inventoryRows.reduce((sum, row) => sum + row.stock, 0).toLocaleString('vi-VN')}</strong><small>không phân bổ theo kho</small></article>
              <article><span>Đạt / dưới ngưỡng tối thiểu</span><strong>{lowStockCount}</strong><small>sản phẩm cần kiểm tra</small></article>
            </section>
            <section aria-labelledby="reports-stock-table-title" className="reports-card">
              <div className="reports-card-heading"><div><h2 id="reports-stock-table-title">Tồn tổng theo sản phẩm (mẫu)</h2><p>Không thể lọc theo kho vì hiện chưa có tồn kho theo từng kho.</p></div></div>
              <div className="reports-table-scroll">
                <table className="reports-table">
                  <thead><tr><th>Mã sản phẩm</th><th>Tên sản phẩm</th><th>Tồn mẫu</th><th>Tồn tối thiểu</th><th>Đánh giá</th></tr></thead>
                  <tbody>
                    {inventoryRows.map(({ product, stock, minimum }) => (
                      <tr key={product.id}>
                        <td>{product.code}</td>
                        <td>{product.name}</td>
                        <td>{stock.toLocaleString('vi-VN')}</td>
                        <td>{minimum.toLocaleString('vi-VN')}</td>
                        <td><span className={`reports-status ${stock <= minimum ? 'reports-status-warning' : ''}`}>{stock <= minimum ? 'Dưới ngưỡng' : 'Đạt ngưỡng'}</span></td>
                      </tr>
                    ))}
                    {!inventoryRows.length && <tr><td className="reports-table-empty" colSpan={5}>Chưa có sản phẩm trong danh mục.</td></tr>}
                  </tbody>
                </table>
              </div>
            </section>
          </div>
        )}

        <p className="reports-data-note">
          Báo cáo hiện lấy từ dữ liệu mẫu. Giá trị phiếu không đồng nghĩa doanh thu hoặc dòng tiền; tồn kho chỉ là tổng mẫu, chưa phải số tồn thực theo kho.
        </p>
      </div>
    </AppShell>
  )
}

export default ReportsPage
