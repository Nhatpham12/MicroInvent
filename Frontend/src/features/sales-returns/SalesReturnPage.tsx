import { useMemo, useState } from 'react'
import type { FormEvent } from 'react'
import { AppShell } from '../../components/AppShell'
import { useExportStore } from '../exports/exportStore'
import type { ExportSlip } from '../exports/exportStore'
import {
  salesReturnRemainingQty,
  salesReturnStatusLabel,
  salesReturnTypeLabel,
  salesReturnWarehouses,
  useSalesReturnStore,
} from './salesReturnStore'
import type {
  CreateSalesReturnInput,
  SalesReturnCondition,
  SalesReturnLine,
  SalesReturnRecord,
  SalesReturnType,
} from './salesReturnStore'
import './SalesReturnPage.css'

type ReturnTab = 'ALL' | 'EXCHANGE' | 'RETURN'
type ReturnLineDraft = { qty: string; serialText: string; condition: SalesReturnCondition }

const money = (amount: number) => `${amount.toLocaleString('vi-VN')} đ`

function dateTimeLabel(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? '—'
    : date.toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })
}

function parseSerials(value: string) {
  return value.split(/[\n,]+/).map((serial) => serial.trim()).filter(Boolean)
}

function deliveryDays(slip: ExportSlip) {
  const deliveredAt = slip.exportedAt ?? slip.createdAt
  const deliveredTime = new Date(deliveredAt).getTime()
  return Number.isFinite(deliveredTime)
    ? Math.max(0, Math.floor((Date.now() - deliveredTime) / 86_400_000))
    : 0
}

function SalesReturnPage() {
  const returns = useSalesReturnStore((state) => state.returns)
  const create = useSalesReturnStore((state) => state.create)
  const complete = useSalesReturnStore((state) => state.complete)
  const cancel = useSalesReturnStore((state) => state.cancel)
  const exportSlips = useExportStore((state) => state.slips)
  const [query, setQuery] = useState('')
  const [typeFilter, setTypeFilter] = useState('')
  const [warehouseFilter, setWarehouseFilter] = useState('')
  const [tab, setTab] = useState<ReturnTab>('ALL')
  const [creating, setCreating] = useState(false)
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [feedback, setFeedback] = useState('')
  const [formError, setFormError] = useState('')
  const [sourceSlipId, setSourceSlipId] = useState('')
  const [returnWarehouseId, setReturnWarehouseId] = useState(1)
  const [returnType, setReturnType] = useState<SalesReturnType>('RETURN')
  const [reason, setReason] = useState('')
  const [feeRate, setFeeRate] = useState('0')
  const [feeAmount, setFeeAmount] = useState('0')
  const [refundAmount, setRefundAmount] = useState('0')
  const [newExportSlipId, setNewExportSlipId] = useState('')
  const [lineDrafts, setLineDrafts] = useState<Record<number, ReturnLineDraft>>({})

  const sourceSlip = exportSlips.find((slip) => slip.id === Number(sourceSlipId))
  const selected = selectedId === null ? undefined : returns.find((item) => item.id === selectedId)
  const sourceSlips = exportSlips.filter((slip) => slip.status === 'EXPORTED')

  const rows = useMemo(() => {
    const needle = query.trim().toLocaleLowerCase('vi')
    return returns.filter((record) => {
      const source = exportSlips.find((slip) => slip.id === record.exportSlipId)
      const searchable = [
        record.code,
        source?.code ?? '',
        source?.customerName ?? '',
        record.reason,
      ].join(' ').toLocaleLowerCase('vi')
      const isExchange = record.returnType !== 'RETURN'
      return searchable.includes(needle) &&
        (!typeFilter || record.returnType === typeFilter) &&
        (!warehouseFilter || String(record.returnWarehouseId) === warehouseFilter) &&
        (tab === 'ALL' || (tab === 'EXCHANGE' && isExchange) || (tab === 'RETURN' && !isExchange))
    })
  }, [exportSlips, query, returns, tab, typeFilter, warehouseFilter])

  function initializeLines(slip: ExportSlip | undefined) {
    if (!slip) {
      setLineDrafts({})
      return
    }
    setLineDrafts(Object.fromEntries(slip.lines.map((_, index) => [
      index,
      { qty: '', serialText: '', condition: 'GOOD' as const },
    ])))
  }

  function openCreate() {
    const firstSlip = sourceSlips[0]
    setFormError('')
    setSourceSlipId(firstSlip ? String(firstSlip.id) : '')
    setReturnWarehouseId(firstSlip?.warehouseId ?? 1)
    setReturnType('RETURN')
    setReason('')
    setFeeRate('0')
    setFeeAmount('0')
    setRefundAmount('0')
    setNewExportSlipId('')
    initializeLines(firstSlip)
    setCreating(true)
  }

  function selectSourceSlip(value: string) {
    const nextSlip = sourceSlips.find((slip) => slip.id === Number(value))
    setSourceSlipId(value)
    setReturnWarehouseId(nextSlip?.warehouseId ?? 1)
    initializeLines(nextSlip)
  }

  function submitCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setFormError('')
    if (!sourceSlip) {
      setFormError('Chỉ có thể chọn phiếu xuất đã giao hàng.')
      return
    }
    const feeRateValue = Number(feeRate)
    const feeAmountValue = Number(feeAmount)
    const refundAmountValue = Number(refundAmount)
    if (!reason.trim()) {
      setFormError('Vui lòng nhập lý do đổi/trả.')
      return
    }
    if ([feeRateValue, feeAmountValue, refundAmountValue].some((value) => !Number.isFinite(value) || value < 0)) {
      setFormError('Phí và tiền hoàn phải là số không âm hợp lệ.')
      return
    }

    const lines: SalesReturnLine[] = sourceSlip.lines.flatMap((line, index) => {
      const draft = lineDrafts[index]
      const qty = Number(draft?.qty)
      if (!Number.isInteger(qty) || qty < 1) return []
      return [{
        exportLineIndex: index,
        productId: line.productId,
        productCode: line.productCode,
        productName: line.productName,
        unit: line.unit,
        hasSerial: line.hasSerial,
        qty,
        serials: parseSerials(draft?.serialText ?? ''),
        condition: draft?.condition ?? 'GOOD',
      }]
    })
    if (!lines.length) {
      setFormError('Nhập số lượng trả cho ít nhất một sản phẩm.')
      return
    }

    const input: CreateSalesReturnInput = {
      exportSlipId: sourceSlip.id,
      returnWarehouseId,
      returnType,
      daysSinceDelivery: deliveryDays(sourceSlip),
      feeRate: feeRateValue,
      feeAmount: feeAmountValue,
      refundAmount: refundAmountValue,
      newExportSlipId: newExportSlipId ? Number(newExportSlipId) : null,
      reason: reason.trim(),
      lines,
    }
    const result = create(input)
    if (result.error || !result.record) {
      setFormError(result.error ?? 'Không thể tạo phiếu đổi/trả.')
      return
    }
    setCreating(false)
    setFeedback(`Đã tạo phiếu ${result.record.code} ở trạng thái nháp.`)
  }

  function completeReturn(record: SalesReturnRecord) {
    if (!window.confirm(`Hoàn tất phiếu ${record.code}? Kiểm tra phí và tiền hoàn đã được xác nhận.`)) return
    const error = complete(record.id)
    if (error) {
      setFormError(error)
      return
    }
    setFormError('')
    setFeedback(`Đã hoàn tất phiếu ${record.code}.`)
  }

  function cancelReturn(record: SalesReturnRecord) {
    if (!window.confirm(`Hủy phiếu ${record.code}?`)) return
    const error = cancel(record.id)
    if (error) {
      setFormError(error)
      return
    }
    setFormError('')
    setFeedback(`Đã hủy phiếu ${record.code}.`)
  }

  function sourceCode(record: SalesReturnRecord) {
    return exportSlips.find((slip) => slip.id === record.exportSlipId)?.code ?? '—'
  }

  const tabs: [ReturnTab, string][] = [
    ['ALL', 'Tất cả'],
    ['EXCHANGE', 'Đổi hàng'],
    ['RETURN', 'Trả hàng'],
  ]

  return (
    <AppShell activePath="/sales-returns">
      <div className="sales-return-page">
        <div className="sales-return-title-row">
          <div>
            <p className="sales-return-breadcrumb">Trang chủ / Nghiệp vụ / Đổi / trả hàng</p>
            <h1>Đổi / trả hàng</h1>
          </div>
          <button className="sales-return-button sales-return-button-primary" onClick={openCreate} type="button">
            <span aria-hidden="true">＋</span> Tạo phiếu đổi/trả
          </button>
        </div>

        <section aria-label="Bộ lọc phiếu đổi trả" className="sales-return-filter-card">
          <label className="sales-return-search">
            <span aria-hidden="true">⌕</span>
            <input
              aria-label="Tìm mã phiếu hoặc phiếu xuất gốc"
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Tìm mã phiếu, phiếu xuất gốc…"
              value={query}
            />
          </label>
          <select aria-label="Loại đổi trả" onChange={(event) => setTypeFilter(event.target.value)} value={typeFilter}>
            <option value="">Mọi loại</option>
            <option value="RETURN">Trả hàng</option>
            <option value="EXCHANGE_HIGHER_EQUAL">Đổi hàng giá trị bằng/cao hơn</option>
            <option value="EXCHANGE_LOWER">Đổi hàng giá trị thấp hơn</option>
          </select>
          <select aria-label="Kho nhận trả" onChange={(event) => setWarehouseFilter(event.target.value)} value={warehouseFilter}>
            <option value="">Tất cả kho nhận trả</option>
            {salesReturnWarehouses.map((warehouse) => (
              <option key={warehouse.id} value={warehouse.id}>{warehouse.code} – {warehouse.name}</option>
            ))}
          </select>
          <button
            className="sales-return-button sales-return-button-secondary"
            onClick={() => {
              setQuery('')
              setTypeFilter('')
              setWarehouseFilter('')
              setTab('ALL')
            }}
            type="button"
          >
            Xóa lọc
          </button>
        </section>

        <section className="sales-return-card">
          <div aria-label="Lọc loại phiếu" className="sales-return-tabs" role="tablist">
            {tabs.map(([value, label]) => (
              <button
                aria-selected={tab === value}
                className={tab === value ? 'is-active' : ''}
                key={value}
                onClick={() => setTab(value)}
                role="tab"
                type="button"
              >
                {label}
              </button>
            ))}
          </div>
          <div className="sales-return-table-scroll">
            <table className="sales-return-table">
              <thead>
                <tr>
                  <th>Mã phiếu</th><th>Phiếu xuất gốc</th><th>Khách hàng</th><th>Loại</th>
                  <th>Kho nhận trả</th><th>Số ngày giao</th><th>Phí</th><th>Ngày tạo</th><th>Trạng thái</th><th />
                </tr>
              </thead>
              <tbody>
                {rows.map((record) => {
                  const source = exportSlips.find((slip) => slip.id === record.exportSlipId)
                  const warehouse = salesReturnWarehouses.find((item) => item.id === record.returnWarehouseId)
                  return (
                    <tr key={record.id}>
                      <td><button className="sales-return-code-link" onClick={() => {
                        setSelectedId(record.id)
                        setFormError('')
                      }} type="button">{record.code}</button></td>
                      <td>{sourceCode(record)}</td>
                      <td>{source?.customerName || '—'}</td>
                      <td>{salesReturnTypeLabel(record.returnType)}</td>
                      <td>{warehouse?.code ?? '—'}</td>
                      <td>{record.daysSinceDelivery}</td>
                      <td>{money(record.feeAmount)}</td>
                      <td>{dateTimeLabel(record.createdAt)}</td>
                      <td><span className={`sales-return-status status-${record.status.toLowerCase()}`}>{salesReturnStatusLabel(record.status)}</span></td>
                      <td><button className="sales-return-row-action" onClick={() => {
                        setSelectedId(record.id)
                        setFormError('')
                      }} type="button">Chi tiết</button></td>
                    </tr>
                  )
                })}
                {rows.length === 0 && <tr><td className="sales-return-no-results" colSpan={10}>Không có phiếu đổi/trả phù hợp.</td></tr>}
              </tbody>
            </table>
          </div>
          <div className="sales-return-footer">
            <span>Hiển thị {rows.length ? 1 : 0}–{rows.length} trong {rows.length} phiếu</span>
            <span className="sales-return-mock-note">Dữ liệu mẫu · chưa nối API</span>
          </div>
        </section>

        {feedback && (
          <div className="sales-return-feedback" role="status">
            {feedback}
            <button aria-label="Đóng thông báo" onClick={() => setFeedback('')} type="button">×</button>
          </div>
        )}

        {creating && (
          <div className="sales-return-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) setCreating(false)
          }}>
            <section aria-labelledby="sales-return-create-title" aria-modal="true" className="sales-return-modal" role="dialog">
              <header className="sales-return-modal-header">
                <div>
                  <h2 id="sales-return-create-title">Tạo phiếu đổi / trả</h2>
                  <p>Chọn phiếu xuất đã giao và khai báo sản phẩm khách trả.</p>
                </div>
                <button aria-label="Đóng" className="sales-return-close-button" onClick={() => setCreating(false)} type="button">×</button>
              </header>
              <form className="sales-return-form" onSubmit={submitCreate}>
                <label>
                  <span>Phiếu xuất gốc <b>*</b></span>
                  <select onChange={(event) => selectSourceSlip(event.target.value)} value={sourceSlipId}>
                    <option value="">Chọn phiếu đã giao</option>
                    {sourceSlips.map((slip) => (
                      <option key={slip.id} value={slip.id}>{slip.code} — {slip.customerName}</option>
                    ))}
                  </select>
                </label>
                <label>
                  <span>Loại phiếu <b>*</b></span>
                  <select onChange={(event) => setReturnType(event.target.value as SalesReturnType)} value={returnType}>
                    <option value="RETURN">Trả hàng</option>
                    <option value="EXCHANGE_HIGHER_EQUAL">Đổi hàng giá trị bằng/cao hơn</option>
                    <option value="EXCHANGE_LOWER">Đổi hàng giá trị thấp hơn</option>
                  </select>
                </label>
                <label>
                  <span>Khách hàng</span>
                  <input readOnly value={sourceSlip?.customerName ?? ''} />
                </label>
                <label>
                  <span>Kho nhận trả <b>*</b></span>
                  <select onChange={(event) => setReturnWarehouseId(Number(event.target.value))} value={returnWarehouseId}>
                    {salesReturnWarehouses.map((warehouse) => (
                      <option key={warehouse.id} value={warehouse.id}>{warehouse.code} – {warehouse.name}</option>
                    ))}
                  </select>
                </label>
                <label>
                  <span>Số ngày từ khi giao</span>
                  <input readOnly value={sourceSlip ? deliveryDays(sourceSlip) : ''} />
                </label>
                <label>
                  <span>Phiếu xuất hàng đổi</span>
                  <select onChange={(event) => setNewExportSlipId(event.target.value)} value={newExportSlipId}>
                    <option value="">Chưa liên kết</option>
                    {exportSlips.filter((slip) => slip.id !== sourceSlip?.id && slip.status !== 'CANCELLED').map((slip) => (
                      <option key={slip.id} value={slip.id}>{slip.code}</option>
                    ))}
                  </select>
                </label>

                <div className="sales-return-lines sales-return-form-full">
                  <div className="sales-return-lines-heading">
                    <div><h3>Sản phẩm khách trả</h3><p>Chỉ ghi nhận hàng có trong phiếu xuất gốc và chưa trả trước đó.</p></div>
                  </div>
                  {sourceSlip?.lines.map((line, index) => {
                    const draft = lineDrafts[index]
                    const remaining = salesReturnRemainingQty(returns, sourceSlip.id, index, line.qty)
                    return (
                      <div className="sales-return-line-editor" key={`${sourceSlip.id}-${index}`}>
                        <div className="sales-return-product">
                          <strong>{line.productName}</strong>
                          <small>{line.productCode} · Đã xuất {line.qty} {line.unit} · Còn trả {remaining}</small>
                        </div>
                        <label>
                          <span>Số lượng trả</span>
                          <input
                            max={remaining}
                            min="0"
                            onChange={(event) => setLineDrafts((current) => ({
                              ...current,
                              [index]: { ...current[index], qty: event.target.value },
                            }))}
                            step="1"
                            type="number"
                            value={draft?.qty ?? ''}
                          />
                        </label>
                        <label>
                          <span>Tình trạng</span>
                          <select
                            onChange={(event) => setLineDrafts((current) => ({
                              ...current,
                              [index]: { ...current[index], condition: event.target.value as SalesReturnCondition },
                            }))}
                            value={draft?.condition ?? 'GOOD'}
                          >
                            <option value="GOOD">Tốt</option>
                            <option value="DAMAGED">Hư hỏng</option>
                          </select>
                        </label>
                        {line.hasSerial && (
                          <label className="sales-return-line-serial">
                            <span>Serial trả</span>
                            <textarea
                              onChange={(event) => setLineDrafts((current) => ({
                                ...current,
                                [index]: { ...current[index], serialText: event.target.value },
                              }))}
                              placeholder="Mỗi serial một dòng hoặc cách nhau bằng dấu phẩy"
                              rows={2}
                              value={draft?.serialText ?? ''}
                            />
                          </label>
                        )}
                      </div>
                    )
                  })}
                  {!sourceSlip && <p className="sales-return-empty-source">Chọn phiếu xuất gốc để xem sản phẩm.</p>}
                </div>

                <div className="sales-return-financials sales-return-form-full">
                  <label>
                    <span>Tỷ lệ phí (%)</span>
                    <input min="0" onChange={(event) => setFeeRate(event.target.value)} step="0.01" type="number" value={feeRate} />
                  </label>
                  <label>
                    <span>Phí đổi/trả</span>
                    <input min="0" onChange={(event) => setFeeAmount(event.target.value)} step="0.01" type="number" value={feeAmount} />
                  </label>
                  <label>
                    <span>Tiền hoàn</span>
                    <input min="0" onChange={(event) => setRefundAmount(event.target.value)} step="0.01" type="number" value={refundAmount} />
                  </label>
                </div>
                <p className="sales-return-policy-note sales-return-form-full">
                  Phí và tiền hoàn đang nhập thủ công; chưa tự tính hoặc ghi nhận giao dịch thanh toán vì chính sách đổi/trả chưa được xác nhận.
                </p>
                <label className="sales-return-form-full">
                  <span>Lý do đổi / trả <b>*</b></span>
                  <input maxLength={255} onChange={(event) => setReason(event.target.value)} value={reason} />
                </label>
                {formError && <p className="sales-return-form-error" role="alert">{formError}</p>}
                <footer className="sales-return-modal-actions">
                  <button className="sales-return-button sales-return-button-secondary" onClick={() => setCreating(false)} type="button">Hủy</button>
                  <button className="sales-return-button sales-return-button-primary" type="submit">Lưu phiếu nháp</button>
                </footer>
              </form>
            </section>
          </div>
        )}

        {selected && (
          <div className="sales-return-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) setSelectedId(null)
          }}>
            <section aria-labelledby="sales-return-detail-title" aria-modal="true" className="sales-return-modal sales-return-detail-modal" role="dialog">
              <header className="sales-return-modal-header">
                <div>
                  <p className="sales-return-detail-kicker">Chi tiết phiếu đổi / trả</p>
                  <h2 id="sales-return-detail-title">{selected.code}</h2>
                  <span className={`sales-return-status status-${selected.status.toLowerCase()}`}>{salesReturnStatusLabel(selected.status)}</span>
                </div>
                <button aria-label="Đóng" className="sales-return-close-button" onClick={() => setSelectedId(null)} type="button">×</button>
              </header>
              <div className="sales-return-detail-content">
                <div className="sales-return-summary-grid">
                  <div><span>Phiếu xuất gốc</span><strong>{sourceCode(selected)}</strong></div>
                  <div><span>Khách hàng</span><strong>{exportSlips.find((slip) => slip.id === selected.exportSlipId)?.customerName ?? '—'}</strong></div>
                  <div><span>Loại</span><strong>{salesReturnTypeLabel(selected.returnType)}</strong></div>
                  <div><span>Kho nhận trả</span><strong>{salesReturnWarehouses.find((item) => item.id === selected.returnWarehouseId)?.code ?? '—'}</strong></div>
                  <div><span>Số ngày từ khi giao</span><strong>{selected.daysSinceDelivery}</strong></div>
                  <div><span>Phiếu xuất hàng đổi</span><strong>{selected.newExportSlipId ? exportSlips.find((slip) => slip.id === selected.newExportSlipId)?.code ?? selected.newExportSlipId : '—'}</strong></div>
                  <div><span>Tỷ lệ phí</span><strong>{selected.feeRate}%</strong></div>
                  <div><span>Phí</span><strong>{money(selected.feeAmount)}</strong></div>
                  <div><span>Tiền hoàn</span><strong>{money(selected.refundAmount)}</strong></div>
                  <div><span>Người tạo</span><strong>{selected.createdBy}</strong></div>
                  <div><span>Ngày tạo</span><strong>{dateTimeLabel(selected.createdAt)}</strong></div>
                  <div className="sales-return-summary-full"><span>Lý do</span><strong>{selected.reason}</strong></div>
                </div>

                <div className="sales-return-detail-lines">
                  <h3>Sản phẩm trả</h3>
                  <div className="sales-return-table-scroll">
                    <table className="sales-return-table sales-return-detail-table">
                      <thead><tr><th>Sản phẩm</th><th>Số lượng</th><th>Serial</th><th>Tình trạng</th></tr></thead>
                      <tbody>
                        {selected.lines.map((line) => (
                          <tr key={line.exportLineIndex}>
                            <td><strong>{line.productName}</strong><small>{line.productCode}</small></td>
                            <td>{line.qty} {line.unit}</td>
                            <td>{line.serials.length ? line.serials.join(', ') : '—'}</td>
                            <td>{line.condition === 'GOOD' ? 'Tốt' : 'Hư hỏng'}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </div>
                <p className="sales-return-policy-note">
                  Hoàn tất ở bản mẫu chỉ đổi trạng thái phiếu; chưa cập nhật tồn kho, công nợ hoặc giao dịch hoàn tiền.
                </p>
                {formError && <p className="sales-return-form-error" role="alert">{formError}</p>}
                <div className="sales-return-detail-actions">
                  <button className="sales-return-button sales-return-button-secondary" onClick={() => setSelectedId(null)} type="button">Đóng</button>
                  {selected.status === 'DRAFT' && (
                    <>
                      <button className="sales-return-button sales-return-button-danger" onClick={() => cancelReturn(selected)} type="button">Hủy phiếu</button>
                      <button className="sales-return-button sales-return-button-primary" onClick={() => completeReturn(selected)} type="button">Hoàn tất phiếu</button>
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

export default SalesReturnPage
