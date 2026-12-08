import { useCallback, useMemo, useState } from 'react'
import { mockSessionUser } from '../auth/mockSession'
import type { FormEvent } from 'react'
import { AppShell } from '../../components/AppShell'
import { useWarehouseStore } from '../warehouses/warehouseStore'
import {
  stocktakeProducts,
  stocktakeStatusLabel,
  stocktakeTotalDifference,
  useStocktakeStore,
} from './stocktakeStore'
import type { CountedStocktakeItem, Stocktake, StocktakeStatus } from './stocktakeStore'
import './StocktakePage.css'

type CountDraft = { actualQty: string; serialText: string; note: string }

const quantity = (value: number) => value.toLocaleString('vi-VN')
const localDateTime = (value: string | null) => {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '—' : date.toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })
}
const parseSerials = (value: string) => value.split(/[\n,]+/).map((serial) => serial.trim()).filter(Boolean)

function StocktakePage() {
  const stocktakes = useStocktakeStore((state) => state.stocktakes)
  const warehouseRecords = useWarehouseStore((state) => state.warehouses)
  const activeWarehouses = warehouseRecords.filter((warehouse) => warehouse.status === 'ACTIVE')
  const defaultWarehouseId = warehouseRecords.find((warehouse) => warehouse.isDefault && warehouse.status === 'ACTIVE')?.id ??
    activeWarehouses[0]?.id ?? 0
  const create = useStocktakeStore((state) => state.create)
  const saveCounts = useStocktakeStore((state) => state.saveCounts)
  const submit = useStocktakeStore((state) => state.submit)
  const approve = useStocktakeStore((state) => state.approve)
  const cancel = useStocktakeStore((state) => state.cancel)
  const [query, setQuery] = useState('')
  const [warehouseFilter, setWarehouseFilter] = useState('')
  const [statusFilter, setStatusFilter] = useState<StocktakeStatus | ''>('')
  const [creating, setCreating] = useState(false)
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [feedback, setFeedback] = useState('')
  const [formError, setFormError] = useState('')
  const [warehouseId, setWarehouseId] = useState(defaultWarehouseId)
  const [allProducts, setAllProducts] = useState(true)
  const [productIds, setProductIds] = useState<number[]>([])
  const [lockTransactions, setLockTransactions] = useState(false)
  const [note, setNote] = useState('')
  const [countDrafts, setCountDrafts] = useState<Record<number, CountDraft>>({})

  const selected = selectedId === null ? undefined : stocktakes.find((item) => item.id === selectedId)
  const warehouseName = useCallback(
    (id: number) => warehouseRecords.find((item) => item.id === id)?.name ?? 'Kho không xác định',
    [warehouseRecords],
  )
  const filteredStocktakes = useMemo(() => {
    const needle = query.trim().toLocaleLowerCase('vi')
    return stocktakes.filter((stocktake) => {
      const searchable = `${stocktake.code} ${warehouseName(stocktake.warehouseId)} ${stocktake.createdBy}`.toLocaleLowerCase('vi')
      return searchable.includes(needle) &&
        (!warehouseFilter || String(stocktake.warehouseId) === warehouseFilter) &&
        (!statusFilter || stocktake.status === statusFilter)
    })
  }, [query, statusFilter, stocktakes, warehouseFilter, warehouseName])

  const summary = useMemo(() => ({
    counting: stocktakes.filter((item) => item.status === 'COUNTING').length,
    pending: stocktakes.filter((item) => item.status === 'PENDING_APPROVAL').length,
    completed: stocktakes.filter((item) => item.status === 'COMPLETED').length,
  }), [stocktakes])

  function openCreate() {
    setWarehouseId(defaultWarehouseId)
    setAllProducts(true)
    setProductIds([])
    setLockTransactions(false)
    setNote('')
    setFormError('')
    setCreating(true)
  }

  function submitCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setFormError('')
    if (!allProducts && !productIds.length) {
      setFormError('Chọn ít nhất một sản phẩm hoặc bật tùy chọn kiểm kê toàn kho.')
      return
    }
    const result = create({ warehouseId, productIds: allProducts ? [] : productIds, lockTransactions, note })
    if (!result.record || result.error) {
      setFormError(result.error ?? 'Không thể tạo phiếu kiểm kê.')
      return
    }
    setCreating(false)
    setSelectedId(result.record.id)
    setCountDrafts(Object.fromEntries(result.record.items.map((item) => [
      item.productId,
      { actualQty: '', serialText: '', note: '' },
    ])))
    setFeedback(`Đã tạo phiếu ${result.record.code}; số lượng hệ thống đã được chụp trong dữ liệu mẫu.`)
  }

  function openDetail(stocktake: Stocktake) {
    setSelectedId(stocktake.id)
    setFormError('')
    setCountDrafts(Object.fromEntries(stocktake.items.map((item) => [
      item.productId,
      {
        actualQty: item.actualQty === null ? '' : String(item.actualQty),
        serialText: item.scannedSerials.join('\n'),
        note: item.note,
      },
    ])))
  }

  function draftItems(stocktake: Stocktake): CountedStocktakeItem[] {
    return stocktake.items.map((item) => {
      const draft = countDrafts[item.productId]
      const actualQty = draft?.actualQty.trim() ?? ''
      return {
        productId: item.productId,
        actualQty: actualQty ? Number(actualQty) : null,
        scannedSerials: parseSerials(draft?.serialText ?? ''),
        note: draft?.note ?? '',
      }
    })
  }

  function handleSaveCounts(stocktake: Stocktake) {
    const error = saveCounts(stocktake.id, draftItems(stocktake))
    if (error) {
      setFormError(error)
      return
    }
    setFormError('')
    setFeedback(`Đã lưu số đếm của phiếu ${stocktake.code}.`)
  }

  function handleSubmit(stocktake: Stocktake) {
    if (!window.confirm(`Gửi phiếu ${stocktake.code} để quản lý duyệt?`)) return
    const saveError = saveCounts(stocktake.id, draftItems(stocktake))
    if (saveError) {
      setFormError(saveError)
      return
    }
    const submitError = submit(stocktake.id)
    if (submitError) {
      setFormError(submitError)
      return
    }
    setFormError('')
    setFeedback(`Đã gửi phiếu ${stocktake.code} chờ duyệt.`)
  }

  function handleApprove(stocktake: Stocktake) {
    if (!window.confirm(`Duyệt phiếu ${stocktake.code}? Bản mẫu chỉ cập nhật trạng thái, không điều chỉnh tồn thật.`)) return
    const error = approve(stocktake.id)
    if (error) {
      setFormError(error)
      return
    }
    setFormError('')
    setFeedback(`Đã duyệt phiếu ${stocktake.code} trong dữ liệu mẫu.`)
  }

  function handleCancel(stocktake: Stocktake) {
    if (!window.confirm(`Hủy phiếu ${stocktake.code}?`)) return
    const error = cancel(stocktake.id)
    if (error) {
      setFormError(error)
      return
    }
    setFormError('')
    setFeedback(`Đã hủy phiếu ${stocktake.code}.`)
  }

  const statusOptions: [StocktakeStatus | '', string][] = [
    ['', 'Tất cả trạng thái'],
    ['DRAFT', 'Nháp'],
    ['COUNTING', 'Đang kiểm kê'],
    ['PENDING_APPROVAL', 'Chờ duyệt'],
    ['COMPLETED', 'Hoàn tất'],
    ['CANCELLED', 'Đã hủy'],
  ]

  return (
    <AppShell activePath="/stocktakes">
      <div className="stocktake-page">
        <div className="stocktake-title-row">
          <div>
            <p className="stocktake-breadcrumb">Trang chủ / Nghiệp vụ / Kiểm kê</p>
            <h1>Kiểm kê kho</h1>
          </div>
          <button className="stocktake-button stocktake-button-primary" onClick={openCreate} type="button">
            <span aria-hidden="true">＋</span> Lập phiếu kiểm kê
          </button>
        </div>

        <div className="stocktake-summary-grid">
          <article><span>Đang kiểm kê</span><strong>{summary.counting}</strong><small>Phiếu cần hoàn tất số đếm</small></article>
          <article><span>Chờ duyệt</span><strong>{summary.pending}</strong><small>Đang chờ quản lý xử lý</small></article>
          <article><span>Đã hoàn tất</span><strong>{summary.completed}</strong><small>Đã duyệt trong dữ liệu mẫu</small></article>
        </div>

        <section aria-label="Bộ lọc phiếu kiểm kê" className="stocktake-filter-card">
          <label className="stocktake-search">
            <span aria-hidden="true">⌕</span>
            <input
              aria-label="Tìm mã phiếu hoặc kho"
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Tìm mã phiếu, kho, người tạo…"
              value={query}
            />
          </label>
          <select aria-label="Lọc kho" onChange={(event) => setWarehouseFilter(event.target.value)} value={warehouseFilter}>
            <option value="">Tất cả kho</option>
            {warehouseRecords.map((warehouse) => <option key={warehouse.id} value={warehouse.id}>{warehouse.code} — {warehouse.name}</option>)}
          </select>
          <select aria-label="Lọc trạng thái" onChange={(event) => setStatusFilter(event.target.value as StocktakeStatus | '')} value={statusFilter}>
            {statusOptions.map(([value, label]) => <option key={value || 'all'} value={value}>{label}</option>)}
          </select>
          <button
            className="stocktake-button stocktake-button-secondary"
            onClick={() => {
              setQuery('')
              setWarehouseFilter('')
              setStatusFilter('')
            }}
            type="button"
          >
            Xóa lọc
          </button>
        </section>

        <section className="stocktake-card">
          <div className="stocktake-card-heading">
            <div><h2>Danh sách phiếu</h2><p>Theo dõi tiến độ kiểm đếm và chênh lệch tồn.</p></div>
            <span className="stocktake-sample-label">Dữ liệu mẫu · chưa nối API</span>
          </div>
          <div className="stocktake-table-scroll">
            <table className="stocktake-table">
              <thead><tr><th>Mã phiếu</th><th>Kho</th><th>Sản phẩm</th><th>Tiến độ</th><th>Chênh lệch</th><th>Khóa giao dịch</th><th>Ngày lập</th><th>Trạng thái</th><th /></tr></thead>
              <tbody>
                {filteredStocktakes.map((stocktake) => {
                  const counted = stocktake.items.filter((item) => item.actualQty !== null).length
                  const difference = stocktakeTotalDifference(stocktake.items)
                  return (
                    <tr key={stocktake.id}>
                      <td><button className="stocktake-code-link" onClick={() => openDetail(stocktake)} type="button">{stocktake.code}</button></td>
                      <td>{warehouseName(stocktake.warehouseId)}</td>
                      <td>{stocktake.items.length}</td>
                      <td>{counted}/{stocktake.items.length}</td>
                      <td className={difference ? (difference > 0 ? 'stocktake-diff-positive' : 'stocktake-diff-negative') : ''}>{difference > 0 ? '+' : ''}{quantity(difference)}</td>
                      <td>{stocktake.lockTransactions ? 'Có' : 'Không'}</td>
                      <td>{localDateTime(stocktake.createdAt)}</td>
                      <td><span className={`stocktake-status status-${stocktake.status.toLowerCase().replace('_', '-')}`}>{stocktakeStatusLabel(stocktake.status)}</span></td>
                      <td><button className="stocktake-row-action" onClick={() => openDetail(stocktake)} type="button">Chi tiết</button></td>
                    </tr>
                  )
                })}
                {filteredStocktakes.length === 0 && <tr><td className="stocktake-empty" colSpan={9}>Không có phiếu kiểm kê phù hợp.</td></tr>}
              </tbody>
            </table>
          </div>
          <div className="stocktake-footer">Hiển thị {filteredStocktakes.length ? 1 : 0}–{filteredStocktakes.length} trong {filteredStocktakes.length} phiếu</div>
        </section>

        <p className="stocktake-warning">
          Bản mẫu không khóa giao dịch kho thật hoặc điều chỉnh tồn. Số tồn theo kho được phân bổ ước tính từ dữ liệu danh mục.
        </p>

        {feedback && (
          <div className="stocktake-feedback" role="status">
            {feedback}
            <button aria-label="Đóng thông báo" onClick={() => setFeedback('')} type="button">×</button>
          </div>
        )}

        {creating && (
          <div className="stocktake-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) setCreating(false)
          }}>
            <section aria-labelledby="stocktake-create-title" aria-modal="true" className="stocktake-modal" role="dialog">
              <header className="stocktake-modal-header">
                <div><h2 id="stocktake-create-title">Lập phiếu kiểm kê</h2><p>Chọn kho và phạm vi sản phẩm cần kiểm đếm.</p></div>
                <button aria-label="Đóng" className="stocktake-close-button" onClick={() => setCreating(false)} type="button">×</button>
              </header>
              <form className="stocktake-form" onSubmit={submitCreate}>
                <label>
                  <span>Kho kiểm kê <b>*</b></span>
                  <select onChange={(event) => setWarehouseId(Number(event.target.value))} value={warehouseId}>
                    {activeWarehouses.map((warehouse) => <option key={warehouse.id} value={warehouse.id}>{warehouse.code} — {warehouse.name}</option>)}
                  </select>
                </label>
                <label className="stocktake-checkbox-label">
                  <input checked={allProducts} onChange={(event) => setAllProducts(event.target.checked)} type="checkbox" />
                  <span>Kiểm kê toàn bộ sản phẩm trong kho</span>
                </label>
                {!allProducts && (
                  <fieldset className="stocktake-product-picker">
                    <legend>Chọn sản phẩm</legend>
                    {stocktakeProducts.map((product) => (
                      <label key={product.id}>
                        <input
                          checked={productIds.includes(product.id)}
                          onChange={(event) => setProductIds((current) => event.target.checked
                            ? [...current, product.id]
                            : current.filter((id) => id !== product.id))}
                          type="checkbox"
                        />
                        <span>{product.code} · {product.name}</span>
                      </label>
                    ))}
                  </fieldset>
                )}
                <label className="stocktake-checkbox-label">
                  <input checked={lockTransactions} onChange={(event) => setLockTransactions(event.target.checked)} type="checkbox" />
                  <span>Yêu cầu khóa giao dịch kho trong khi kiểm kê</span>
                </label>
                <label className="stocktake-form-full">
                  <span>Ghi chú</span>
                  <textarea maxLength={500} onChange={(event) => setNote(event.target.value)} rows={3} value={note} />
                </label>
                <p className="stocktake-warning stocktake-form-full">
                  Chọn sản phẩm cụ thể nhưng không chọn dòng nào sẽ tạo phiếu toàn kho. Bản mẫu không khóa giao dịch thật.
                </p>
                {formError && <p className="stocktake-error" role="alert">{formError}</p>}
                <footer className="stocktake-modal-actions">
                  <button className="stocktake-button stocktake-button-secondary" onClick={() => setCreating(false)} type="button">Hủy</button>
                  <button className="stocktake-button stocktake-button-primary" type="submit">Tạo phiếu</button>
                </footer>
              </form>
            </section>
          </div>
        )}

        {selected && (
          <div className="stocktake-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) setSelectedId(null)
          }}>
            <section aria-labelledby="stocktake-detail-title" aria-modal="true" className="stocktake-modal stocktake-detail-modal" role="dialog">
              <header className="stocktake-modal-header">
                <div>
                  <p className="stocktake-detail-kicker">Chi tiết kiểm kê · {warehouseName(selected.warehouseId)}</p>
                  <h2 id="stocktake-detail-title">{selected.code}</h2>
                  <span className={`stocktake-status status-${selected.status.toLowerCase().replace('_', '-')}`}>{stocktakeStatusLabel(selected.status)}</span>
                </div>
                <button aria-label="Đóng" className="stocktake-close-button" onClick={() => setSelectedId(null)} type="button">×</button>
              </header>
              <div className="stocktake-detail-content">
                <div className="stocktake-detail-meta">
                  <div><span>Người lập</span><strong>{selected.createdBy}</strong></div>
                  <div><span>Ngày lập</span><strong>{localDateTime(selected.createdAt)}</strong></div>
                  <div><span>Khóa giao dịch</span><strong>{selected.lockTransactions ? 'Có yêu cầu khóa' : 'Không'}</strong></div>
                  {selected.approvedBy && <div><span>Người duyệt</span><strong>{selected.approvedBy}</strong></div>}
                  {selected.note && <div className="stocktake-meta-full"><span>Ghi chú phiếu</span><strong>{selected.note}</strong></div>}
                </div>
                <div className="stocktake-detail-heading">
                  <div><h3>Danh sách kiểm đếm</h3><p>Tổng chênh lệch: <strong>{quantity(stocktakeTotalDifference(selected.items))}</strong></p></div>
                  <span>{selected.items.filter((item) => item.actualQty !== null).length}/{selected.items.length} đã đếm</span>
                </div>
                <div className="stocktake-table-scroll">
                  <table className="stocktake-table stocktake-count-table">
                    <thead><tr><th>Sản phẩm</th><th>Tồn hệ thống</th><th>Thực tế</th><th>Chênh lệch</th><th>Serial quét</th><th>Ghi chú dòng</th></tr></thead>
                    <tbody>
                      {selected.items.map((item) => {
                        const draft = countDrafts[item.productId]
                        const draftQty = draft?.actualQty.trim() ? Number(draft.actualQty) : null
                        const difference = draftQty === null ? null : draftQty - item.systemQty
                        const editable = ['DRAFT', 'COUNTING'].includes(selected.status)
                        return (
                          <tr key={item.productId}>
                            <td><strong>{item.productName}</strong><small>{item.productCode} · {item.unit}{item.hasSerial ? ' · Serial' : ''}</small></td>
                            <td>{quantity(item.systemQty)}</td>
                            <td>
                              {editable
                                ? <input aria-label={`Số lượng thực tế ${item.productName}`} className="stocktake-count-input" min="0" onChange={(event) => setCountDrafts((current) => ({
                                    ...current,
                                    [item.productId]: { ...current[item.productId], actualQty: event.target.value },
                                  }))} step="1" type="number" value={draft?.actualQty ?? ''} />
                                : item.actualQty === null ? '—' : quantity(item.actualQty)}
                            </td>
                            <td className={difference === null ? '' : difference > 0 ? 'stocktake-diff-positive' : difference < 0 ? 'stocktake-diff-negative' : ''}>
                              {difference === null ? '—' : `${difference > 0 ? '+' : ''}${quantity(difference)}`}
                            </td>
                            <td>
                              {item.hasSerial
                                ? editable
                                  ? <textarea aria-label={`Serial đã quét ${item.productName}`} onChange={(event) => setCountDrafts((current) => ({
                                      ...current,
                                      [item.productId]: { ...current[item.productId], serialText: event.target.value },
                                    }))} placeholder="Mỗi serial một dòng" rows={2} value={draft?.serialText ?? ''} />
                                  : item.scannedSerials.join(', ') || '—'
                                : '—'}
                            </td>
                            <td>
                              {editable
                                ? <input aria-label={`Ghi chú dòng ${item.productName}`} onChange={(event) => setCountDrafts((current) => ({
                                    ...current,
                                    [item.productId]: { ...current[item.productId], note: event.target.value },
                                  }))} value={draft?.note ?? ''} />
                                : item.note || '—'}
                            </td>
                          </tr>
                        )
                      })}
                    </tbody>
                  </table>
                </div>
                <p className="stocktake-warning">Số đếm và thao tác trong màn này chỉ nằm trong trình duyệt; duyệt mẫu không tạo điều chỉnh tồn thực.</p>
                {formError && <p className="stocktake-error" role="alert">{formError}</p>}
                <div className="stocktake-detail-actions">
                  <button className="stocktake-button stocktake-button-secondary" onClick={() => setSelectedId(null)} type="button">Đóng</button>
                  {['DRAFT', 'COUNTING'].includes(selected.status) && (
                    <>
                      <button className="stocktake-button stocktake-button-danger" onClick={() => handleCancel(selected)} type="button">Hủy phiếu</button>
                      <button className="stocktake-button stocktake-button-secondary" onClick={() => handleSaveCounts(selected)} type="button">Lưu số đếm</button>
                      <button className="stocktake-button stocktake-button-primary" onClick={() => handleSubmit(selected)} type="button">Gửi duyệt</button>
                    </>
                  )}
                  {selected.status === 'PENDING_APPROVAL' && (
                    <>
                      <button className="stocktake-button stocktake-button-danger" onClick={() => handleCancel(selected)} type="button">Hủy phiếu</button>
                      <button
                        className="stocktake-button stocktake-button-primary"
                        disabled={!mockSessionUser.roles.includes('MANAGER') || selected.createdByUserId === mockSessionUser.id}
                        onClick={() => handleApprove(selected)}
                        title={!mockSessionUser.roles.includes('MANAGER')
                          ? 'Chỉ quản lý mới được duyệt.'
                          : selected.createdByUserId === mockSessionUser.id
                            ? 'Người lập phiếu không được tự duyệt.'
                            : undefined}
                        type="button"
                      >
                        Duyệt kiểm kê
                      </button>
                    </>
                  )}
                </div>
              </div>
            </section>
          </div>
        )}
      </div>
    </AppShell>
  )
}

export default StocktakePage
