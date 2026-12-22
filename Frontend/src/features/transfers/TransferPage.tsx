import { useMemo, useState } from 'react'
import type { FormEvent } from 'react'
import { AppShell } from '../../components/AppShell'
import '../inventory/stockAvailabilityBootstrap'
import { hasMockRole } from '../auth/mockAuth'
import { getWarehouseTransactionLock } from '../stocktakes/stocktakeStore'
import { useWarehouseStore } from '../warehouses/warehouseStore'
import {
  transferProducts,
  transferStatusLabel,
  transferWarehouse,
  useTransferStore,
} from './transferStore'
import type {
  CreateTransferInput,
  TransferLineInput,
  TransferDiscrepancyResolution,
  TransferSlip,
} from './transferStore'
import './TransferPage.css'

type TransferTab = 'ALL' | 'OUTGOING' | 'INCOMING' | 'PENDING' | 'IN_TRANSIT' | 'DISCREPANCY'
type TransferLineDraft = { key: number; productId: number | null; qty: string; serialText: string }

const money = (amount: number) => `${amount.toLocaleString('vi-VN')} đ`

function dateLabel(value: string | null) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '—' : date.toLocaleDateString('vi-VN')
}

function dateTimeLabel(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? '—'
    : date.toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })
}

function localDateValue(date: Date) {
  const adjusted = new Date(date.getTime() - date.getTimezoneOffset() * 60_000)
  return adjusted.toISOString().slice(0, 10)
}

function parseSerials(value: string) {
  return value.split(/[\n,]+/).map((serial) => serial.trim()).filter(Boolean)
}

function TransferPage() {
  const [now] = useState(() => Date.now())
  const transfers = useTransferStore((state) => state.transfers)
  const canOperate = hasMockRole(['STOREKEEPER', 'MANAGER'])
  const canManage = hasMockRole(['MANAGER'])
  const warehouseRecords = useWarehouseStore((state) => state.warehouses)
  const activeWarehouses = warehouseRecords.filter((warehouse) => warehouse.status === 'ACTIVE')
  const defaultWarehouseId = warehouseRecords.find((warehouse) => warehouse.isDefault && warehouse.status === 'ACTIVE')?.id ??
    activeWarehouses[0]?.id ?? 0
  const secondWarehouseId = activeWarehouses.find((warehouse) =>
    warehouse.id !== defaultWarehouseId && !getWarehouseTransactionLock(warehouse.id),
  )?.id ?? activeWarehouses.find((warehouse) => warehouse.id !== defaultWarehouseId)?.id ?? defaultWarehouseId
  const create = useTransferStore((state) => state.create)
  const update = useTransferStore((state) => state.update)
  const submit = useTransferStore((state) => state.submit)
  const approve = useTransferStore((state) => state.approve)
  const reject = useTransferStore((state) => state.reject)
  const ship = useTransferStore((state) => state.ship)
  const receive = useTransferStore((state) => state.receive)
  const resolveDiscrepancy = useTransferStore((state) => state.resolveDiscrepancy)
  const completeReceived = useTransferStore((state) => state.completeReceived)
  const completeDiscrepancy = useTransferStore((state) => state.completeDiscrepancy)
  const cancel = useTransferStore((state) => state.cancel)
  const [query, setQuery] = useState('')
  const [fromFilter, setFromFilter] = useState('')
  const [toFilter, setToFilter] = useState('')
  const [tab, setTab] = useState<TransferTab>('ALL')
  const [creating, setCreating] = useState(false)
  const [editingId, setEditingId] = useState<number | null>(null)
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [feedback, setFeedback] = useState('')
  const [formError, setFormError] = useState('')
  const [fromWarehouseId, setFromWarehouseId] = useState(defaultWarehouseId)
  const [toWarehouseId, setToWarehouseId] = useState(secondWarehouseId)
  const [expectedDate, setExpectedDate] = useState('')
  const [shippingMethod, setShippingMethod] = useState<CreateTransferInput['shippingMethod']>('INTERNAL')
  const [trackingNo, setTrackingNo] = useState('')
  const [shippingCost, setShippingCost] = useState('0')
  const [reason, setReason] = useState('')
  const [note, setNote] = useState('')
  const [draftLines, setDraftLines] = useState<TransferLineDraft[]>([])
  const [shippingTracking, setShippingTracking] = useState('')
  const [receivedDraft, setReceivedDraft] = useState<Record<number, {
    qty: string
    serials: string
    damagedQty: string
    damagedSerials: string
  }>>({})

  const selected = selectedId === null ? undefined : transfers.find((item) => item.id === selectedId)
  const selectedLocked = selected
    ? Boolean(getWarehouseTransactionLock(selected.fromWarehouseId) || getWarehouseTransactionLock(selected.toWarehouseId))
    : false
  const formLocked = Boolean(getWarehouseTransactionLock(fromWarehouseId) || getWarehouseTransactionLock(toWarehouseId))
  const sourceProducts = transferProducts(fromWarehouseId)

  const rows = useMemo(() => {
    const needle = query.trim().toLocaleLowerCase('vi')
    return transfers.filter((transfer) => {
      const source = transferWarehouse(transfer.fromWarehouseId)
      const destination = transferWarehouse(transfer.toWarehouseId)
      const searchable = [
        transfer.code,
        transfer.reason,
        ...transfer.lines.flatMap((line) => [line.productCode, line.productName]),
      ].join(' ').toLocaleLowerCase('vi')
      const tabMatch =
        tab === 'ALL' ||
        (tab === 'OUTGOING' && transfer.fromWarehouseId === 1) ||
        (tab === 'INCOMING' && transfer.toWarehouseId === 1) ||
        (tab === 'PENDING' && transfer.status === 'PENDING') ||
        (tab === 'IN_TRANSIT' && transfer.status === 'IN_TRANSIT') ||
        (tab === 'DISCREPANCY' && transfer.status === 'DISCREPANCY')
      return searchable.includes(needle) &&
        (!fromFilter || String(transfer.fromWarehouseId) === fromFilter) &&
        (!toFilter || String(transfer.toWarehouseId) === toFilter) &&
        Boolean(source && destination) &&
        tabMatch
    })
  }, [fromFilter, query, tab, toFilter, transfers])

  function resetForm() {
    setEditingId(null)
    setFormError('')
    setFromWarehouseId(defaultWarehouseId)
    setToWarehouseId(secondWarehouseId)
    setExpectedDate('')
    setShippingMethod('INTERNAL')
    setTrackingNo('')
    setShippingCost('0')
    setReason('')
    setNote('')
    const firstProduct = transferProducts(defaultWarehouseId)[0]
    setDraftLines([{ key: Date.now(), productId: firstProduct?.id ?? null, qty: '1', serialText: '' }])
    setCreating(true)
  }

  function openEdit(transfer: TransferSlip) {
    setEditingId(transfer.id)
    setFormError('')
    setFromWarehouseId(transfer.fromWarehouseId)
    setToWarehouseId(transfer.toWarehouseId)
    setExpectedDate(transfer.expectedDate)
    setShippingMethod(transfer.shippingMethod)
    setTrackingNo(transfer.trackingNo)
    setShippingCost(String(transfer.shippingCost))
    setReason(transfer.reason)
    setNote(transfer.note)
    setDraftLines(transfer.lines.map((line, index) => ({
      key: Date.now() + index,
      productId: line.productId,
      qty: String(line.qtySent),
      serialText: line.serialsSent.join(', '),
    })))
    setCreating(true)
  }

  function changeSourceWarehouse(value: number) {
    setFromWarehouseId(value)
    if (value === toWarehouseId) {
      setToWarehouseId(activeWarehouses.find((warehouse) => warehouse.id !== value)?.id ?? 0)
    }
    setDraftLines((lines) => lines.map((line) => ({ ...line, productId: null, serialText: '' })))
  }

  function validateAndCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setFormError('')
    const action = (event.nativeEvent as SubmitEvent).submitter
    const submitForApproval = action instanceof HTMLButtonElement && action.value === 'submit'
    const parsedCost = Number(shippingCost)

    if (fromWarehouseId === toWarehouseId) {
      setFormError('Kho nguồn và kho đích phải khác nhau.')
      return
    }
    if (!draftLines.length || draftLines.some((line) => line.productId === null)) {
      setFormError('Thêm ít nhất một sản phẩm hợp lệ vào phiếu.')
      return
    }
    if (!reason.trim()) {
      setFormError('Vui lòng nhập lý do chuyển kho.')
      return
    }
    if (!Number.isFinite(parsedCost) || parsedCost < 0) {
      setFormError('Phí vận chuyển phải là số không âm.')
      return
    }
    if (expectedDate && expectedDate < localDateValue(new Date())) {
      setFormError('Ngày dự kiến phải từ hôm nay trở đi.')
      return
    }

    const lineInputs: TransferLineInput[] = []
    const seenProducts = new Set<number>()
    const seenSerials = new Set<string>()
    for (const line of draftLines) {
      const product = sourceProducts.find((item) => item.id === line.productId)
      const quantity = Number(line.qty)
      if (!product || !Number.isInteger(quantity) || quantity < 1 || quantity > 2_147_483_647) {
        setFormError('Sản phẩm và số lượng phải hợp lệ.')
        return
      }
      if (seenProducts.has(product.id)) {
        setFormError('Mỗi sản phẩm chỉ được thêm một lần vào phiếu.')
        return
      }
      if (quantity > product.available) {
        setFormError(`${product.code}: tồn khả dụng tại kho nguồn chỉ còn ${product.available} ${product.unit}.`)
        return
      }
      const serials = parseSerials(line.serialText)
      if (product.hasSerial && serials.length !== quantity) {
        setFormError(`${product.code}: số serial phải khớp với số lượng chuyển.`)
        return
      }
      if (!product.hasSerial && serials.length) {
        setFormError(`${product.code} không quản lý theo serial.`)
        return
      }
      for (const serial of serials) {
        const key = serial.toLocaleLowerCase()
        if (seenSerials.has(key)) {
          setFormError(`Serial ${serial} bị trùng trong phiếu.`)
          return
        }
        seenSerials.add(key)
      }
      seenProducts.add(product.id)
      lineInputs.push({ productId: product.id, qtySent: quantity, serialsSent: serials })
    }

    const input: CreateTransferInput = {
      fromWarehouseId,
      toWarehouseId,
      expectedDate,
      shippingMethod,
      trackingNo,
      shippingCost: parsedCost,
      reason,
      note,
      lines: lineInputs,
      submitForApproval,
    }
    if (editingId !== null) {
      const error = update(editingId, input)
      if (error) {
        setFormError(error)
        return
      }
      setCreating(false)
      setFeedback(`Đã cập nhật phiếu ${transfers.find((item) => item.id === editingId)?.code ?? ''}.`)
      return
    }
    const result = create(input)
    if (result.error || !result.record) {
      setFormError(result.error ?? 'Không thể tạo phiếu chuyển.')
      return
    }
    setCreating(false)
    const statusMessage = result.record.status === 'APPROVED'
      ? 'đã được tự động duyệt.'
      : result.record.status === 'PENDING'
        ? 'đã gửi chờ duyệt.'
        : 'đã lưu dạng nháp.'
    setFeedback(`Phiếu ${result.record.code} ${statusMessage}`)
  }

  function openDetails(transfer: TransferSlip) {
    setSelectedId(transfer.id)
    setShippingTracking(transfer.trackingNo)
    setReceivedDraft(Object.fromEntries(transfer.lines.map((line) => [
      line.id,
      {
        qty: String(line.qtySent),
        serials: line.serialsSent.join(', '),
        damagedQty: '0',
        damagedSerials: '',
      },
    ])))
    setFormError('')
  }

  function submitDraft() {
    if (selectedId === null || !selected) return
    const error = submit(selectedId)
    if (error) {
      setFormError(error)
      return
    }
    const next = useTransferStore.getState().transfers.find((item) => item.id === selectedId)
    setFormError('')
    setFeedback(next?.status === 'APPROVED'
      ? `Phiếu ${selected.code} đã được tự động duyệt.`
      : `Đã gửi phiếu ${selected.code} chờ duyệt.`)
  }

  function runAction(action: (id: number) => string | null, successMessage: string) {
    if (selectedId === null) return
    const error = action(selectedId)
    if (error) {
      setFormError(error)
      return
    }
    setFormError('')
    setFeedback(successMessage)
  }

  function confirmShipment() {
    if (!selected) return
    if (selected.shippingMethod === 'CARRIER' && !shippingTracking.trim()) {
      setFormError('Nhập mã vận đơn trước khi xuất chuyển bằng đơn vị vận chuyển.')
      return
    }
    if (selectedId === null) return
    const error = ship(selectedId, shippingTracking)
    if (error) {
      setFormError(error)
      return
    }
    setFormError('')
    setFeedback(`Phiếu ${selected.code} đang được vận chuyển.`)
  }

  function confirmReceipt() {
    if (!selected || selectedId === null) return
    const lines = selected.lines.map((line) => {
      const draft = receivedDraft[line.id]
      return {
        lineId: line.id,
        qtyReceived: Number(draft?.qty),
        serialsReceived: parseSerials(draft?.serials ?? ''),
        qtyDamaged: line.hasSerial ? parseSerials(draft?.damagedSerials ?? '').length : Number(draft?.damagedQty ?? 0),
        serialsDamaged: parseSerials(draft?.damagedSerials ?? ''),
      }
    })
    const error = receive(selectedId, lines)
    if (error) {
      setFormError(error)
      return
    }
    setFormError('')
    setFeedback(`Đã ghi nhận hàng nhận của phiếu ${selected.code}.`)
  }

  function confirmCancel() {
    if (!selected || selectedId === null) return
    if (!window.confirm(`Hủy phiếu chuyển ${selected.code}?`)) return
    runAction(cancel, `Đã hủy phiếu ${selected.code}.`)
  }

  const tabs: [TransferTab, string][] = [
    ['ALL', 'Tất cả'],
    ['OUTGOING', 'Chuyển đi'],
    ['INCOMING', 'Chuyển đến'],
    ['PENDING', 'Chờ duyệt'],
    ['IN_TRANSIT', 'Đang vận chuyển'],
    ['DISCREPANCY', 'Có sai lệch'],
  ]

  return (
    <AppShell activePath="/transfers">
      <div className="transfer-page">
        <div className="transfer-title-row">
          <div>
            <p className="transfer-breadcrumb">Trang chủ / Nghiệp vụ / Chuyển kho</p>
            <h1>Chuyển kho</h1>
          </div>
          {canOperate && (
            <button className="transfer-button transfer-button-primary" onClick={resetForm} type="button">
              <span aria-hidden="true">＋</span> Tạo phiếu chuyển
            </button>
          )}
        </div>

        <section aria-label="Bộ lọc phiếu chuyển kho" className="transfer-filter-card">
          <label className="transfer-search">
            <span aria-hidden="true">⌕</span>
            <input
              aria-label="Tìm mã phiếu hoặc sản phẩm"
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Tìm mã phiếu, sản phẩm…"
              value={query}
            />
          </label>
          <select aria-label="Kho nguồn" onChange={(event) => setFromFilter(event.target.value)} value={fromFilter}>
            <option value="">Tất cả kho nguồn</option>
            {warehouseRecords.map((warehouse) => (
              <option key={warehouse.id} value={warehouse.id}>{warehouse.code} – {warehouse.name}</option>
            ))}
          </select>
          <select aria-label="Kho đích" onChange={(event) => setToFilter(event.target.value)} value={toFilter}>
            <option value="">Tất cả kho đích</option>
            {warehouseRecords.map((warehouse) => (
              <option key={warehouse.id} value={warehouse.id}>{warehouse.code} – {warehouse.name}</option>
            ))}
          </select>
          <button
            className="transfer-button transfer-button-secondary"
            onClick={() => {
              setQuery('')
              setFromFilter('')
              setToFilter('')
              setTab('ALL')
            }}
            type="button"
          >
            Xóa lọc
          </button>
        </section>

        <section className="transfer-card">
          <div aria-label="Lọc phiếu chuyển" className="transfer-tabs" role="tablist">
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
          <div className="transfer-table-scroll">
            <table className="transfer-table">
              <thead>
                <tr>
                  <th>Mã phiếu</th><th>Kho nguồn</th><th>Kho đích</th><th>Số SP</th>
                  <th>Người tạo</th><th>Trạng thái</th><th>Ngày dự kiến</th><th>Ngày tạo</th><th />
                </tr>
              </thead>
              <tbody>
                {rows.map((transfer) => (
                  <tr key={transfer.id}>
                    <td>
                      <button className="transfer-code-link" onClick={() => openDetails(transfer)} type="button">
                        {transfer.code}
                      </button>
                    </td>
                    <td>{transferWarehouse(transfer.fromWarehouseId)?.code ?? '—'}</td>
                    <td>{transferWarehouse(transfer.toWarehouseId)?.code ?? '—'}</td>
                    <td>{transfer.lines.reduce((sum, line) => sum + line.qtySent, 0)}</td>
                    <td>{transfer.createdBy}</td>
                    <td>
                      <span className={`transfer-status status-${transfer.status.toLowerCase().replace('_', '-')}`}>
                        {transferStatusLabel(transfer.status)}
                      </span>
                    </td>
                    <td>{dateLabel(transfer.expectedDate)}</td>
                    <td>{dateTimeLabel(transfer.createdAt)}</td>
                    <td><button className="transfer-row-action" onClick={() => openDetails(transfer)} type="button">Chi tiết</button></td>
                  </tr>
                ))}
                {rows.length === 0 && <tr><td className="transfer-no-results" colSpan={9}>Không có phiếu chuyển phù hợp.</td></tr>}
              </tbody>
            </table>
          </div>
          <div className="transfer-footer">
            <span>Hiển thị {rows.length ? 1 : 0}–{rows.length} trong {rows.length} phiếu</span>
            <span className="transfer-mock-note">Dữ liệu mẫu · chưa nối API</span>
          </div>
        </section>

        {feedback && (
          <div className="transfer-feedback" role="status">
            {feedback}
            <button aria-label="Đóng thông báo" onClick={() => setFeedback('')} type="button">×</button>
          </div>
        )}

        {creating && (
          <div className="transfer-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) setCreating(false)
          }}>
            <section aria-labelledby="transfer-create-title" aria-modal="true" className="transfer-modal" role="dialog">
              <header className="transfer-modal-header">
                <div>
                  <h2 id="transfer-create-title">{editingId === null ? 'Tạo phiếu chuyển kho' : 'Sửa phiếu chuyển kho'}</h2>
                  <p>Chọn hai kho khác nhau và khai báo hàng hóa cần điều chuyển.</p>
                </div>
                <button aria-label="Đóng" className="transfer-close-button" onClick={() => setCreating(false)} type="button">×</button>
              </header>
              <form className="transfer-form" onSubmit={validateAndCreate}>
                {formLocked && (
                  <p className="transfer-form-error transfer-form-full" role="alert">
                    Kho nguồn hoặc kho đích đang khóa giao dịch để kiểm kê. Không thể lưu phiếu.
                  </p>
                )}
                <label className="transfer-product-label">
                  <span>Kho nguồn <b>*</b></span>
                  <select onChange={(event) => changeSourceWarehouse(Number(event.target.value))} value={fromWarehouseId}>
                    {activeWarehouses.map((warehouse) => (
                      <option key={warehouse.id} value={warehouse.id}>{warehouse.code} – {warehouse.name}</option>
                    ))}
                  </select>
                </label>
                <label>
                  <span>Kho đích <b>*</b></span>
                  <select onChange={(event) => setToWarehouseId(Number(event.target.value))} value={toWarehouseId}>
                    {activeWarehouses.filter((warehouse) => warehouse.id !== fromWarehouseId).map((warehouse) => (
                      <option key={warehouse.id} value={warehouse.id}>{warehouse.code} – {warehouse.name}</option>
                    ))}
                  </select>
                </label>
                <label>
                  <span>Ngày dự kiến</span>
                  <input min={localDateValue(new Date(now))} onChange={(event) => setExpectedDate(event.target.value)} type="date" value={expectedDate} />
                </label>
                <label>
                  <span>Hình thức vận chuyển <b>*</b></span>
                  <select onChange={(event) => setShippingMethod(event.target.value as CreateTransferInput['shippingMethod'])} value={shippingMethod}>
                    <option value="INTERNAL">Vận chuyển nội bộ</option>
                    <option value="CARRIER">Đơn vị vận chuyển</option>
                  </select>
                </label>
                {shippingMethod === 'CARRIER' && (
                  <label>
                    <span>Mã vận đơn</span>
                    <input onChange={(event) => setTrackingNo(event.target.value)} placeholder="Nhập mã vận đơn" value={trackingNo} />
                  </label>
                )}
                <label>
                  <span>Phí vận chuyển</span>
                  <input min="0" onChange={(event) => setShippingCost(event.target.value)} step="1000" type="number" value={shippingCost} />
                </label>
                <label className="transfer-form-full">
                  <span>Lý do chuyển <b>*</b></span>
                  <input maxLength={255} onChange={(event) => setReason(event.target.value)} placeholder="Ví dụ: Bổ sung hàng cho kho nhận" value={reason} />
                </label>
                <div className="transfer-lines transfer-form-full">
                  <div className="transfer-lines-heading">
                    <div><h3>Danh sách sản phẩm</h3><p>Tồn khả dụng được tính theo kho nguồn.</p></div>
                    <button
                      className="transfer-button transfer-button-secondary"
                      onClick={() => setDraftLines((lines) => [...lines, { key: Date.now(), productId: null, qty: '1', serialText: '' }])}
                      type="button"
                    >
                      ＋ Thêm sản phẩm
                    </button>
                  </div>
                  {draftLines.map((line) => {
                    const product = sourceProducts.find((item) => item.id === line.productId)
                    const selectedProductIds = draftLines.filter((item) => item.key !== line.key).map((item) => item.productId)
                    return (
                      <div className="transfer-line-editor" key={line.key}>
                        <label>
                          <span>Sản phẩm <b>*</b></span>
                          <select
                            onChange={(event) => setDraftLines((lines) => lines.map((item) => item.key === line.key
                              ? { ...item, productId: event.target.value ? Number(event.target.value) : null, serialText: '' }
                              : item))}
                            value={line.productId ?? ''}
                          >
                            <option value="">Chọn sản phẩm</option>
                            {sourceProducts.filter((item) => !selectedProductIds.includes(item.id)).map((item) => (
                              <option key={item.id} value={item.id}>{item.code} – {item.name}</option>
                            ))}
                          </select>
                          {product && <small>Còn {product.available} {product.unit}</small>}
                        </label>
                        <label>
                          <span>Số lượng <b>*</b></span>
                          <input
                            max={product?.available ?? 2_147_483_647}
                            min="1"
                            onChange={(event) => setDraftLines((lines) => lines.map((item) => item.key === line.key ? { ...item, qty: event.target.value } : item))}
                            step="1"
                            type="number"
                            value={line.qty}
                          />
                        </label>
                        {product?.hasSerial && (
                          <label className="transfer-line-serial">
                            <span>Serial <b>*</b></span>
                            <textarea
                              onChange={(event) => setDraftLines((lines) => lines.map((item) => item.key === line.key ? { ...item, serialText: event.target.value } : item))}
                              placeholder="Mỗi serial một dòng hoặc cách nhau bằng dấu phẩy"
                              rows={2}
                              value={line.serialText}
                            />
                          </label>
                        )}
                        <button
                          aria-label="Xóa sản phẩm"
                          className="transfer-remove-line"
                          onClick={() => setDraftLines((lines) => lines.filter((item) => item.key !== line.key))}
                          type="button"
                        >
                          ×
                        </button>
                      </div>
                    )
                  })}
                </div>
                <label className="transfer-form-full">
                  <span>Ghi chú</span>
                  <textarea maxLength={2000} onChange={(event) => setNote(event.target.value)} rows={2} value={note} />
                </label>
                {formError && <p className="transfer-form-error" role="alert">{formError}</p>}
                <footer className="transfer-modal-actions">
                  <button className="transfer-button transfer-button-secondary" onClick={() => setCreating(false)} type="button">Hủy</button>
                  <button className="transfer-button transfer-button-secondary" disabled={formLocked} name="action" type="submit" value="draft">
                    {editingId === null ? 'Lưu nháp' : 'Cập nhật'}
                  </button>
                  {editingId === null && (
                    <button className="transfer-button transfer-button-primary" disabled={formLocked} name="action" type="submit" value="submit">Gửi duyệt</button>
                  )}
                </footer>
              </form>
            </section>
          </div>
        )}

        {selected && (
          <div className="transfer-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) setSelectedId(null)
          }}>
            <section aria-labelledby="transfer-detail-title" aria-modal="true" className="transfer-modal transfer-detail-modal" role="dialog">
              <header className="transfer-modal-header">
                <div>
                  <p className="transfer-detail-kicker">Chi tiết phiếu chuyển</p>
                  <h2 id="transfer-detail-title">{selected.code}</h2>
                  <span className={`transfer-status status-${selected.status.toLowerCase().replace('_', '-')}`}>
                    {transferStatusLabel(selected.status)}
                  </span>
                </div>
                <button aria-label="Đóng" className="transfer-close-button" onClick={() => setSelectedId(null)} type="button">×</button>
              </header>
              <div className="transfer-detail-content">
                <div className="transfer-summary-grid">
                  <div><span>Kho nguồn</span><strong>{transferWarehouse(selected.fromWarehouseId)?.code} – {transferWarehouse(selected.fromWarehouseId)?.name}</strong></div>
                  <div><span>Kho đích</span><strong>{transferWarehouse(selected.toWarehouseId)?.code} – {transferWarehouse(selected.toWarehouseId)?.name}</strong></div>
                  <div><span>Người tạo</span><strong>{selected.createdBy}</strong></div>
                  {selected.approvedBy && <div><span>Người duyệt</span><strong>{selected.approvedBy}</strong></div>}
                  <div><span>Ngày dự kiến</span><strong>{dateLabel(selected.expectedDate)}</strong></div>
                  <div><span>Hình thức</span><strong>{selected.shippingMethod === 'CARRIER' ? 'Đơn vị vận chuyển' : 'Vận chuyển nội bộ'}</strong></div>
                  <div><span>Mã vận đơn</span><strong>{selected.trackingNo || '—'}</strong></div>
                  <div><span>Tổng giá trị hàng</span><strong>{money(selected.totalValue)}</strong></div>
                  <div className="transfer-summary-full"><span>Lý do</span><strong>{selected.reason}</strong></div>
                  {selected.rejectReason && <div className="transfer-summary-full"><span>Lý do từ chối trước đó</span><strong>{selected.rejectReason}</strong></div>}
                  {selected.note && <div className="transfer-summary-full"><span>Ghi chú</span><strong>{selected.note}</strong></div>}
                </div>

                <div className="transfer-detail-lines">
                  <h3>Sản phẩm trong phiếu</h3>
                  <div className="transfer-table-scroll">
                    <table className="transfer-table transfer-detail-table">
                      <thead><tr>
                        <th>Sản phẩm</th><th>SL chuyển</th><th>Serial chuyển</th>
                        {selected.status === 'IN_TRANSIT' && <><th>SL nhận / serial nhận</th><th>Hàng hỏng</th></>}
                      </tr></thead>
                      <tbody>
                        {selected.lines.map((line) => (
                          <tr key={line.id}>
                            <td><strong>{line.productName}</strong><small>{line.productCode}</small></td>
                            <td>{line.qtySent} {line.unit}</td>
                            <td>{line.serialsSent.length ? line.serialsSent.join(', ') : '—'}</td>
                            {selected.status === 'IN_TRANSIT' && (
                              <td className="transfer-receive-cell">
                                <input
                                  aria-label={`Số lượng nhận ${line.productName}`}
                                  min="0"
                                  onChange={(event) => setReceivedDraft((draft) => ({
                                    ...draft,
                                    [line.id]: { ...draft[line.id], qty: event.target.value },
                                  }))}
                                  step="1"
                                  type="number"
                                  value={receivedDraft[line.id]?.qty ?? ''}
                                />
                                {line.hasSerial && (
                                  <textarea
                                    aria-label={`Serial nhận ${line.productName}`}
                                    onChange={(event) => setReceivedDraft((draft) => ({
                                      ...draft,
                                      [line.id]: { ...draft[line.id], serials: event.target.value },
                                    }))}
                                    rows={2}
                                    value={receivedDraft[line.id]?.serials ?? ''}
                                  />
                                )}
                                {line.hasSerial && <small>Chỉ nhận serial có trong phiếu chuyển.</small>}
                              </td>
                            )}
                            {selected.status === 'IN_TRANSIT' && (
                              <td className="transfer-receive-cell">
                                {line.hasSerial ? (
                                  <textarea
                                    aria-label={`Serial hỏng ${line.productName}`}
                                    onChange={(event) => setReceivedDraft((draft) => ({
                                      ...draft,
                                      [line.id]: { ...draft[line.id], damagedSerials: event.target.value },
                                    }))}
                                    placeholder="Serial hỏng (nếu có)"
                                    rows={2}
                                    value={receivedDraft[line.id]?.damagedSerials ?? ''}
                                  />
                                ) : (
                                  <input
                                    aria-label={`Số lượng hỏng ${line.productName}`}
                                    min="0"
                                    onChange={(event) => setReceivedDraft((draft) => ({
                                      ...draft,
                                      [line.id]: { ...draft[line.id], damagedQty: event.target.value },
                                    }))}
                                    step="1"
                                    type="number"
                                    value={receivedDraft[line.id]?.damagedQty ?? '0'}
                                  />
                                )}
                              </td>
                            )}
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                  {selected.status === 'DISCREPANCY' && (
                    <div className="transfer-discrepancy-note" role="group" aria-label="Xử lý sai lệch">
                      <p>Sai lệch phải được xử lý riêng từng dòng trước khi hoàn tất.</p>
                      {selected.discrepancies.map((discrepancy) => {
                        const line = selected.lines.find((item) => item.id === discrepancy.lineId)
                        const labels = { MISSING: 'Thiếu', DAMAGED: 'Hỏng', EXCESS: 'Thừa' }
                        return (
                          <label className="transfer-discrepancy-row" key={discrepancy.id}>
                            <span>
                              {line?.productName ?? 'Sản phẩm'} · {labels[discrepancy.type]} {discrepancy.qty}
                              {discrepancy.serials.length > 0 && ` · ${discrepancy.serials.join(', ')}`}
                            </span>
                            <select
                              aria-label={`Cách xử lý ${labels[discrepancy.type]} ${line?.productName ?? ''}`}
                              disabled={!canManage || Boolean(discrepancy.resolution)}
                              onChange={(event) => {
                                const resolution = event.target.value as TransferDiscrepancyResolution
                                const error = resolveDiscrepancy(selected.id, discrepancy.id, resolution)
                                if (error) setFormError(error)
                                else {
                                  setFormError('')
                                  setFeedback('Đã cập nhật cách xử lý sai lệch.')
                                }
                              }}
                              value={discrepancy.resolution ?? ''}
                            >
                              <option value="">Chọn cách xử lý</option>
                              {discrepancy.type === 'MISSING' && <option value="RESEND">Gửi bù</option>}
                              {discrepancy.type !== 'EXCESS' && <option value="LOSS">Ghi nhận mất / hỏng</option>}
                              <option value="RETURN_TO_SOURCE">Trả về kho nguồn</option>
                            </select>
                          </label>
                        )
                      })}
                    </div>
                  )}
                  {selected.status === 'RECEIVED' && (
                    <p className="transfer-received-note" role="status">Đã nhận đủ hàng. Hoàn tất phiếu để đóng luồng chuyển kho.</p>
                  )}
                </div>

                {selectedLocked && (
                  <p className="transfer-form-error" role="alert">Kho nguồn hoặc kho đích đang khóa giao dịch để kiểm kê.</p>
                )}
                {selected.status === 'APPROVED' && selected.shippingMethod === 'CARRIER' && (
                  <label className="transfer-shipping-input">
                    <span>Mã vận đơn <b>*</b></span>
                    <input onChange={(event) => setShippingTracking(event.target.value)} value={shippingTracking} />
                  </label>
                )}

                {formError && <p className="transfer-form-error" role="alert">{formError}</p>}
                <div className="transfer-detail-actions">
                  <button className="transfer-button transfer-button-secondary" onClick={() => setSelectedId(null)} type="button">Đóng</button>
                  {selected.status === 'DRAFT' && canOperate && (
                    <>
                      <button className="transfer-button transfer-button-danger" disabled={selectedLocked} onClick={confirmCancel} type="button">Hủy phiếu</button>
                      <button className="transfer-button transfer-button-secondary" disabled={selectedLocked} onClick={() => openEdit(selected)} type="button">Sửa phiếu</button>
                      <button className="transfer-button transfer-button-primary" disabled={selectedLocked} onClick={submitDraft} type="button">Gửi duyệt</button>
                    </>
                  )}
                  {selected.status === 'PENDING' && (
                    <>
                      {canOperate && <button className="transfer-button transfer-button-danger" disabled={selectedLocked} onClick={confirmCancel} type="button">Hủy phiếu</button>}
                      {canManage && <button className="transfer-button transfer-button-secondary" onClick={() => {
                        const reason = window.prompt('Nhập lý do từ chối phiếu:')
                        if (reason === null) return
                        const error = reject(selected.id, reason)
                        if (error) setFormError(error)
                        else {
                          setFormError('')
                          setFeedback(`Đã từ chối phiếu ${selected.code} và chuyển về nháp.`)
                        }
                      }} type="button">Từ chối</button>}
                      {canManage && <button className="transfer-button transfer-button-primary" disabled={selectedLocked} onClick={() => runAction(approve, `Đã duyệt phiếu ${selected.code}.`)} type="button">Duyệt phiếu</button>}
                    </>
                  )}
                  {selected.status === 'APPROVED' && canOperate && (
                    <>
                      <button className="transfer-button transfer-button-danger" disabled={selectedLocked} onClick={confirmCancel} type="button">Hủy phiếu</button>
                      <button className="transfer-button transfer-button-primary" disabled={selectedLocked} onClick={confirmShipment} type="button">Xuất chuyển</button>
                    </>
                  )}
                  {selected.status === 'IN_TRANSIT' && canOperate && (
                    <button className="transfer-button transfer-button-primary" disabled={selectedLocked} onClick={confirmReceipt} type="button">Xác nhận nhận hàng</button>
                  )}
                  {selected.status === 'RECEIVED' && canManage && (
                    <button className="transfer-button transfer-button-primary" onClick={() => runAction(completeReceived, `Đã hoàn tất phiếu ${selected.code}.`)} type="button">Hoàn tất phiếu</button>
                  )}
                  {selected.status === 'DISCREPANCY' && canManage && (
                    <button
                      className="transfer-button transfer-button-primary"
                      disabled={selected.discrepancies.some((item) => !item.resolution)}
                      onClick={() => {
                        if (window.confirm('Xác nhận hoàn tất phiếu sau khi xử lý tất cả sai lệch?')) {
                          const error = completeDiscrepancy(selected.id)
                          if (error) setFormError(error)
                          else {
                            setFormError('')
                            setFeedback(`Đã hoàn tất phiếu ${selected.code} sau khi xử lý sai lệch.`)
                          }
                        }
                      }}
                      type="button"
                    >
                      Hoàn tất sai lệch
                    </button>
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

export default TransferPage
