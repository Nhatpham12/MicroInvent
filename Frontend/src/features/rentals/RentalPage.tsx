import { useMemo, useState } from 'react'
import type { FormEvent } from 'react'
import { AppShell } from '../../components/AppShell'
import { useWarehouseStore } from '../warehouses/warehouseStore'
import {
  rentalCustomers,
  rentalDaysUntil,
  rentalOverdueDays,
  rentalProducts,
  rentalRemainingQty,
  rentalStatus,
  rentalStatusLabel,
  rentalTypeLabel,
  useRentalStore,
} from './rentalStore'
import type {
  CreateRentalItemInput,
  RentalContract,
  RentalItemCondition,
  RentalReturnLineInput,
  RentalType,
} from './rentalStore'
import './RentalPage.css'

type RentalTab = 'ALL' | 'ACTIVE' | 'DUE_SOON' | 'OVERDUE' | 'RETURNED'
type RentalLineDraft = { key: number; productId: number | null; qty: string; dailyRate: string; serialText: string }
type ReturnLineDraft = { qty: string; serialText: string; condition: RentalItemCondition }

const money = (amount: number) => `${amount.toLocaleString('vi-VN')} đ`

function localDateValue(date = new Date()) {
  const adjusted = new Date(date.getTime() - date.getTimezoneOffset() * 60_000)
  return adjusted.toISOString().slice(0, 10)
}

function dateLabel(value: string) {
  const date = new Date(`${value}T00:00:00`)
  return Number.isNaN(date.getTime()) ? '—' : date.toLocaleDateString('vi-VN')
}

function parseSerials(value: string) {
  return value.split(/[\n,]+/).map((serial) => serial.trim()).filter(Boolean)
}

function RentalPage() {
  const contracts = useRentalStore((state) => state.contracts)
  const warehouseRecords = useWarehouseStore((state) => state.warehouses)
  const activeWarehouses = warehouseRecords.filter((warehouse) => warehouse.status === 'ACTIVE')
  const defaultWarehouseId = warehouseRecords.find((warehouse) => warehouse.isDefault && warehouse.status === 'ACTIVE')?.id ??
    activeWarehouses[0]?.id ?? 0
  const returns = useRentalStore((state) => state.returns)
  const create = useRentalStore((state) => state.create)
  const processReturn = useRentalStore((state) => state.processReturn)
  const cancel = useRentalStore((state) => state.cancel)
  const [query, setQuery] = useState('')
  const [typeFilter, setTypeFilter] = useState('')
  const [warehouseFilter, setWarehouseFilter] = useState('')
  const [tab, setTab] = useState<RentalTab>('ALL')
  const [creating, setCreating] = useState(false)
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [returning, setReturning] = useState(false)
  const [feedback, setFeedback] = useState('')
  const [formError, setFormError] = useState('')
  const [rentalType, setRentalType] = useState<RentalType>('RENT')
  const [warehouseId, setWarehouseId] = useState(defaultWarehouseId)
  const [customerId, setCustomerId] = useState('')
  const [startDate, setStartDate] = useState(localDateValue())
  const [dueDate, setDueDate] = useState('')
  const [depositAmount, setDepositAmount] = useState('0')
  const [note, setNote] = useState('')
  const [draftLines, setDraftLines] = useState<RentalLineDraft[]>([])
  const [returnWarehouseId, setReturnWarehouseId] = useState(defaultWarehouseId)
  const [returnDate, setReturnDate] = useState(localDateValue())
  const [penaltyAmount, setPenaltyAmount] = useState('0')
  const [depositDeducted, setDepositDeducted] = useState('0')
  const [returnNote, setReturnNote] = useState('')
  const [returnDraft, setReturnDraft] = useState<Record<number, ReturnLineDraft>>({})

  const selected = selectedId === null ? undefined : contracts.find((contract) => contract.id === selectedId)
  const availableProducts = useMemo(() => rentalProducts(warehouseId, contracts), [contracts, warehouseId])

  const rows = useMemo(() => {
    const needle = query.trim().toLocaleLowerCase('vi')
    return contracts.filter((contract) => {
      const currentStatus = rentalStatus(contract)
      const searchable = [
        contract.code,
        contract.customerName,
        ...contract.items.flatMap((item) => [item.productCode, item.productName]),
      ].join(' ').toLocaleLowerCase('vi')
      const dueIn = rentalDaysUntil(contract.dueDate)
      const tabMatch =
        tab === 'ALL' ||
        (tab === 'ACTIVE' && ['ACTIVE', 'PARTIAL_RETURNED'].includes(currentStatus)) ||
        (tab === 'DUE_SOON' && ['ACTIVE', 'PARTIAL_RETURNED'].includes(currentStatus) && dueIn >= 0 && dueIn <= 7) ||
        (tab === 'OVERDUE' && currentStatus === 'OVERDUE') ||
        (tab === 'RETURNED' && currentStatus === 'RETURNED')
      return searchable.includes(needle) &&
        (!typeFilter || contract.rentalType === typeFilter) &&
        (!warehouseFilter || String(contract.warehouseId) === warehouseFilter) &&
        tabMatch
    })
  }, [contracts, query, tab, typeFilter, warehouseFilter])

  const selectedReturns = selected ? returns.filter((record) => record.contractId === selected.id) : []
  const depositAlreadyDeducted = selectedReturns.reduce((sum, record) => sum + record.depositDeducted, 0)
  const depositRemaining = Math.max(0, (selected?.depositAmount ?? 0) - depositAlreadyDeducted)

  function openCreate() {
    const firstProduct = rentalProducts(defaultWarehouseId, contracts).find((product) => product.available > 0)
    setFormError('')
    setRentalType('RENT')
    setWarehouseId(defaultWarehouseId)
    setCustomerId('')
    setStartDate(localDateValue())
    setDueDate('')
    setDepositAmount('0')
    setNote('')
    setDraftLines([{ key: Date.now(), productId: firstProduct?.id ?? null, qty: '1', dailyRate: '', serialText: '' }])
    setCreating(true)
  }

  function changeWarehouse(nextWarehouseId: number) {
    setWarehouseId(nextWarehouseId)
    setDraftLines((lines) => lines.map((line) => ({ ...line, productId: null, serialText: '' })))
  }

  function validateAndCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setFormError('')
    const parsedDeposit = Number(depositAmount)
    if (!customerId) {
      setFormError('Vui lòng chọn khách hàng.')
      return
    }
    if (!startDate || !dueDate || dueDate < startDate) {
      setFormError('Ngày trả phải bằng hoặc sau ngày bắt đầu.')
      return
    }
    if (!Number.isFinite(parsedDeposit) || parsedDeposit < 0) {
      setFormError('Tiền cọc phải là số không âm.')
      return
    }
    if (!draftLines.length || draftLines.some((line) => line.productId === null)) {
      setFormError('Thêm ít nhất một sản phẩm hợp lệ vào hợp đồng.')
      return
    }

    const items: CreateRentalItemInput[] = []
    const seenProducts = new Set<number>()
    const seenSerials = new Set<string>()
    for (const line of draftLines) {
      const product = availableProducts.find((item) => item.id === line.productId)
      const quantity = Number(line.qty)
      const dailyRate = rentalType === 'LOAN' ? 0 : Number(line.dailyRate)
      if (!product || !Number.isInteger(quantity) || quantity < 1 || quantity > 2_147_483_647) {
        setFormError('Sản phẩm và số lượng phải hợp lệ.')
        return
      }
      if (seenProducts.has(product.id)) {
        setFormError('Mỗi sản phẩm chỉ được thêm một lần vào hợp đồng.')
        return
      }
      if (quantity > product.available) {
        setFormError(`${product.code}: tồn khả dụng tại kho chỉ còn ${product.available} ${product.unit}.`)
        return
      }
      if (rentalType === 'RENT' && (!Number.isFinite(dailyRate) || dailyRate <= 0)) {
        setFormError(`${product.code}: giá thuê mỗi ngày phải lớn hơn 0.`)
        return
      }
      const serials = parseSerials(line.serialText)
      if (product.hasSerial && serials.length !== quantity) {
        setFormError(`${product.code}: số serial phải khớp với số lượng.`)
        return
      }
      if (!product.hasSerial && serials.length) {
        setFormError(`${product.code} không quản lý theo serial.`)
        return
      }
      for (const serial of serials) {
        const key = serial.toLocaleLowerCase()
        if (seenSerials.has(key)) {
          setFormError(`Serial ${serial} bị trùng trong hợp đồng.`)
          return
        }
        seenSerials.add(key)
      }
      seenProducts.add(product.id)
      items.push({ productId: product.id, qty: quantity, dailyRate, serials })
    }

    const created = create({
      rentalType,
      warehouseId,
      customerId: Number(customerId),
      startDate,
      dueDate,
      depositAmount: parsedDeposit,
      note,
      items,
    })
    if (created.error || !created.contract) {
      setFormError(created.error ?? 'Không thể tạo hợp đồng thuê / mượn.')
      return
    }
    setCreating(false)
    setFeedback(`Đã tạo hợp đồng ${created.contract.code}.`)
  }

  function openDetails(contract: RentalContract) {
    setSelectedId(contract.id)
    setReturning(false)
    setFormError('')
  }

  function openReturn(contract: RentalContract) {
    setSelectedId(contract.id)
    setReturning(true)
    setFormError('')
    setReturnWarehouseId(activeWarehouses.some((warehouse) => warehouse.id === contract.warehouseId)
      ? contract.warehouseId
      : defaultWarehouseId)
    setReturnDate(localDateValue())
    setPenaltyAmount('0')
    setDepositDeducted('0')
    setReturnNote('')
    setReturnDraft(Object.fromEntries(contract.items.map((item) => [
      item.id,
      {
        qty: String(rentalRemainingQty(item)),
        serialText: item.serials.filter((serial) => !item.returnedSerials.includes(serial)).join(', '),
        condition: 'GOOD' as const,
      },
    ])))
  }

  function submitReturn(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!selected) return
    setFormError('')
    const items: RentalReturnLineInput[] = selected.items
      .map((item) => {
        const draft = returnDraft[item.id]
        const quantity = Number(draft?.qty)
        return {
          itemId: item.id,
          qty: quantity,
          serials: parseSerials(draft?.serialText ?? ''),
          condition: draft?.condition ?? 'GOOD',
        }
      })
      .filter((item) => Number.isInteger(item.qty) && item.qty > 0)
    if (!items.length) {
      setFormError('Nhập số lượng trả cho ít nhất một sản phẩm.')
      return
    }
    const error = processReturn({
      contractId: selected.id,
      returnWarehouseId,
      returnDate,
      penaltyAmount: Number(penaltyAmount),
      depositDeducted: Number(depositDeducted),
      note: returnNote,
      items,
    })
    if (error) {
      setFormError(error)
      return
    }
    setReturning(false)
    setFeedback(`Đã ghi nhận trả hàng cho hợp đồng ${selected.code}.`)
  }

  function cancelContract(contract: RentalContract) {
    if (!window.confirm(`Hủy hợp đồng ${contract.code}?`)) return
    const error = cancel(contract.id)
    if (error) {
      setFormError(error)
      return
    }
    setFormError('')
    setFeedback(`Đã hủy hợp đồng ${contract.code}.`)
  }

  const tabs: [RentalTab, string][] = [
    ['ALL', 'Tất cả'],
    ['ACTIVE', 'Đang thuê/mượn'],
    ['DUE_SOON', 'Sắp đến hạn'],
    ['OVERDUE', 'Quá hạn'],
    ['RETURNED', 'Đã trả'],
  ]

  return (
    <AppShell activePath="/rentals">
      <div className="rental-page">
        <div className="rental-title-row">
          <div>
            <p className="rental-breadcrumb">Trang chủ / Nghiệp vụ / Thuê / mượn</p>
            <h1>Thuê / mượn</h1>
          </div>
          <button className="rental-button rental-button-primary" onClick={openCreate} type="button">
            <span aria-hidden="true">＋</span> Tạo hợp đồng
          </button>
        </div>

        <section aria-label="Bộ lọc hợp đồng thuê mượn" className="rental-filter-card">
          <label className="rental-search">
            <span aria-hidden="true">⌕</span>
            <input
              aria-label="Tìm mã hợp đồng hoặc khách hàng"
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Tìm mã HĐ, khách hàng…"
              value={query}
            />
          </label>
          <select aria-label="Loại hợp đồng" onChange={(event) => setTypeFilter(event.target.value)} value={typeFilter}>
            <option value="">Mọi loại</option>
            <option value="RENT">Thuê</option>
            <option value="LOAN">Mượn</option>
          </select>
          <select aria-label="Kho" onChange={(event) => setWarehouseFilter(event.target.value)} value={warehouseFilter}>
            <option value="">Tất cả kho</option>
            {warehouseRecords.map((warehouse) => (
              <option key={warehouse.id} value={warehouse.id}>{warehouse.code} – {warehouse.name}</option>
            ))}
          </select>
          <button
            className="rental-button rental-button-secondary"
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

        <section className="rental-card">
          <div aria-label="Lọc trạng thái hợp đồng" className="rental-tabs" role="tablist">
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
          <div className="rental-table-scroll">
            <table className="rental-table">
              <thead>
                <tr>
                  <th>Mã HĐ</th><th>Loại</th><th>Khách hàng</th><th>Kho</th><th>Hạn trả</th>
                  <th>Tiền cọc</th><th>Tiền thuê</th><th>Trạng thái</th><th>Thao tác</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((contract) => {
                  const status = rentalStatus(contract)
                  const daysLeft = rentalDaysUntil(contract.dueDate)
                  return (
                    <tr key={contract.id}>
                      <td><button className="rental-code-link" onClick={() => openDetails(contract)} type="button">{contract.code}</button></td>
                      <td>{rentalTypeLabel(contract.rentalType)}</td>
                      <td>{contract.customerName}</td>
                      <td>{warehouseRecords.find((warehouse) => warehouse.id === contract.warehouseId)?.code ?? '—'}</td>
                      <td className={status === 'OVERDUE' ? 'rental-date-overdue' : status !== 'RETURNED' && daysLeft >= 0 && daysLeft <= 7 ? 'rental-date-soon' : ''}>
                        {dateLabel(contract.dueDate)}
                        {status !== 'RETURNED' && daysLeft >= 0 && daysLeft <= 7 && <small>Còn {daysLeft} ngày</small>}
                        {status === 'OVERDUE' && <small>Trễ {rentalOverdueDays(contract.dueDate)} ngày</small>}
                      </td>
                      <td>{money(contract.depositAmount)}</td>
                      <td>{money(contract.totalRent)}</td>
                      <td><span className={`rental-status status-${status.toLowerCase().replace('_', '-')}`}>{rentalStatusLabel(status)}</span></td>
                      <td>
                        <div className="rental-row-actions">
                          <button className="rental-text-button" onClick={() => openDetails(contract)} type="button">Chi tiết</button>
                          {!['RETURNED', 'CANCELLED'].includes(status) && (
                            <button className="rental-text-button rental-return-button" onClick={() => openReturn(contract)} type="button">Nhận trả</button>
                          )}
                        </div>
                      </td>
                    </tr>
                  )
                })}
                {rows.length === 0 && <tr><td className="rental-no-results" colSpan={9}>Không có hợp đồng phù hợp.</td></tr>}
              </tbody>
            </table>
          </div>
          <div className="rental-footer">
            <span>Hiển thị {rows.length ? 1 : 0}–{rows.length} trong {rows.length} hợp đồng</span>
            <span className="rental-mock-note">Dữ liệu mẫu · chưa nối API</span>
          </div>
        </section>

        {feedback && (
          <div className="rental-feedback" role="status">
            {feedback}
            <button aria-label="Đóng thông báo" onClick={() => setFeedback('')} type="button">×</button>
          </div>
        )}

        {creating && (
          <div className="rental-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) setCreating(false)
          }}>
            <section aria-labelledby="rental-create-title" aria-modal="true" className="rental-modal" role="dialog">
              <header className="rental-modal-header">
                <div>
                  <h2 id="rental-create-title">Tạo hợp đồng thuê / mượn</h2>
                  <p>Khai báo khách hàng, thời hạn và thiết bị bàn giao.</p>
                </div>
                <button aria-label="Đóng" className="rental-close-button" onClick={() => setCreating(false)} type="button">×</button>
              </header>
              <form className="rental-form" onSubmit={validateAndCreate}>
                <label>
                  <span>Loại hợp đồng <b>*</b></span>
                  <select onChange={(event) => setRentalType(event.target.value as RentalType)} value={rentalType}>
                    <option value="RENT">Thuê</option>
                    <option value="LOAN">Mượn</option>
                  </select>
                </label>
                <label>
                  <span>Kho xuất <b>*</b></span>
                  <select onChange={(event) => changeWarehouse(Number(event.target.value))} value={warehouseId}>
                    {activeWarehouses.map((warehouse) => (
                      <option key={warehouse.id} value={warehouse.id}>{warehouse.code} – {warehouse.name}</option>
                    ))}
                  </select>
                </label>
                <label>
                  <span>Khách hàng <b>*</b></span>
                  <select onChange={(event) => setCustomerId(event.target.value)} value={customerId}>
                    <option value="">Chọn khách hàng</option>
                    {rentalCustomers.map((customer) => <option key={customer.id} value={customer.id}>{customer.name}</option>)}
                  </select>
                </label>
                <label>
                  <span>Tiền cọc</span>
                  <input min="0" onChange={(event) => setDepositAmount(event.target.value)} step="0.01" type="number" value={depositAmount} />
                </label>
                <label>
                  <span>Ngày bắt đầu <b>*</b></span>
                  <input onChange={(event) => setStartDate(event.target.value)} required type="date" value={startDate} />
                </label>
                <label>
                  <span>Hạn trả <b>*</b></span>
                  <input min={startDate} onChange={(event) => setDueDate(event.target.value)} required type="date" value={dueDate} />
                </label>

                <div className="rental-lines rental-form-full">
                  <div className="rental-lines-heading">
                    <div><h3>Thiết bị bàn giao</h3><p>Chỉ chọn sản phẩm còn tồn khả dụng tại kho đã chọn.</p></div>
                    <button
                      className="rental-button rental-button-secondary"
                      onClick={() => setDraftLines((lines) => [...lines, { key: Date.now(), productId: null, qty: '1', dailyRate: '', serialText: '' }])}
                      type="button"
                    >
                      ＋ Thêm thiết bị
                    </button>
                  </div>
                  {draftLines.map((line) => {
                    const product = availableProducts.find((item) => item.id === line.productId)
                    const usedProductIds = draftLines.filter((item) => item.key !== line.key).map((item) => item.productId)
                    return (
                      <div className="rental-line-editor" key={line.key}>
                        <label className="rental-product-label">
                          <span>Sản phẩm <b>*</b></span>
                          <select
                            onChange={(event) => setDraftLines((lines) => lines.map((item) => item.key === line.key
                              ? { ...item, productId: event.target.value ? Number(event.target.value) : null, serialText: '' }
                              : item))}
                            value={line.productId ?? ''}
                          >
                            <option value="">Chọn sản phẩm</option>
                            {availableProducts.filter((item) => !usedProductIds.includes(item.id)).map((item) => (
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
                        {rentalType === 'RENT' && (
                          <label>
                            <span>Giá thuê / ngày / SP <b>*</b></span>
                            <input
                              min="0"
                              onChange={(event) => setDraftLines((lines) => lines.map((item) => item.key === line.key ? { ...item, dailyRate: event.target.value } : item))}
                              step="0.01"
                              type="number"
                              value={line.dailyRate}
                            />
                          </label>
                        )}
                        {product?.hasSerial && (
                          <label className="rental-line-serial">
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
                          aria-label="Xóa thiết bị"
                          className="rental-remove-line"
                          onClick={() => setDraftLines((lines) => lines.filter((item) => item.key !== line.key))}
                          type="button"
                        >
                          ×
                        </button>
                      </div>
                    )
                  })}
                </div>
                <label className="rental-form-full">
                  <span>Ghi chú</span>
                  <textarea maxLength={2000} onChange={(event) => setNote(event.target.value)} rows={2} value={note} />
                </label>
                {formError && <p className="rental-form-error" role="alert">{formError}</p>}
                <footer className="rental-modal-actions">
                  <button className="rental-button rental-button-secondary" onClick={() => setCreating(false)} type="button">Hủy</button>
                  <button className="rental-button rental-button-primary" type="submit">Tạo hợp đồng</button>
                </footer>
              </form>
            </section>
          </div>
        )}

        {selected && (
          <div className="rental-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) {
              setSelectedId(null)
              setReturning(false)
            }
          }}>
            <section aria-labelledby="rental-detail-title" aria-modal="true" className="rental-modal rental-detail-modal" role="dialog">
              <header className="rental-modal-header">
                <div>
                  <p className="rental-detail-kicker">Chi tiết hợp đồng</p>
                  <h2 id="rental-detail-title">{selected.code}</h2>
                  <span className={`rental-status status-${rentalStatus(selected).toLowerCase().replace('_', '-')}`}>
                    {rentalStatusLabel(rentalStatus(selected))}
                  </span>
                </div>
                <button aria-label="Đóng" className="rental-close-button" onClick={() => {
                  setSelectedId(null)
                  setReturning(false)
                }} type="button">×</button>
              </header>
              <div className="rental-detail-content">
                <div className="rental-summary-grid">
                  <div><span>Loại hợp đồng</span><strong>{rentalTypeLabel(selected.rentalType)}</strong></div>
                  <div><span>Khách hàng</span><strong>{selected.customerName}</strong></div>
                  <div><span>Kho xuất</span><strong>{warehouseRecords.find((item) => item.id === selected.warehouseId)?.code ?? '—'}</strong></div>
                  <div><span>Ngày bắt đầu</span><strong>{dateLabel(selected.startDate)}</strong></div>
                  <div><span>Hạn trả</span><strong>{dateLabel(selected.dueDate)}</strong></div>
                  <div><span>Người tạo</span><strong>{selected.createdBy}</strong></div>
                  <div><span>Tiền cọc</span><strong>{money(selected.depositAmount)}</strong></div>
                  <div><span>Tiền thuê</span><strong>{money(selected.totalRent)}</strong></div>
                  <div><span>Đã thanh toán</span><strong>{money(selected.paidAmount)}</strong></div>
                  <div><span>Tiền phạt đã ghi nhận</span><strong>{money(selected.penaltyAmount)}</strong></div>
                  {selected.note && <div className="rental-summary-full"><span>Ghi chú</span><strong>{selected.note}</strong></div>}
                </div>

                <div className="rental-detail-lines">
                  <h3>Thiết bị trong hợp đồng</h3>
                  <div className="rental-table-scroll">
                    <table className="rental-table rental-detail-table">
                      <thead><tr><th>Sản phẩm</th><th>SL thuê/mượn</th><th>Đã trả</th><th>Còn giữ</th><th>Giá thuê/ngày</th><th>Serial</th></tr></thead>
                      <tbody>
                        {selected.items.map((item) => (
                          <tr key={item.id}>
                            <td><strong>{item.productName}</strong><small>{item.productCode}</small></td>
                            <td>{item.qty} {item.unit}</td>
                            <td>{item.returnedQty}</td>
                            <td>{rentalRemainingQty(item)}</td>
                            <td>{money(item.dailyRate)}</td>
                            <td>{item.serials.length ? item.serials.join(', ') : '—'}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </div>

                {selectedReturns.length > 0 && (
                  <div className="rental-return-history">
                    <h3>Lịch sử nhận trả</h3>
                    {selectedReturns.map((record) => (
                      <div className="rental-return-history-row" key={record.id}>
                        <strong>{record.code}</strong>
                        <span>{dateLabel(record.returnDate)} · {record.overdueDays} ngày trễ</span>
                        <span>Phạt ghi nhận: {money(record.penaltyAmount)}</span>
                      </div>
                    ))}
                  </div>
                )}

                {returning && (
                  <form className="rental-return-form" onSubmit={submitReturn}>
                    <h3>Ghi nhận trả thiết bị</h3>
                    <div className="rental-return-meta">
                      <label>
                        <span>Kho nhận trả <b>*</b></span>
                        <select onChange={(event) => setReturnWarehouseId(Number(event.target.value))} value={returnWarehouseId}>
                          {activeWarehouses.map((warehouse) => (
                            <option key={warehouse.id} value={warehouse.id}>{warehouse.code} – {warehouse.name}</option>
                          ))}
                        </select>
                      </label>
                      <label>
                        <span>Ngày nhận <b>*</b></span>
                        <input onChange={(event) => setReturnDate(event.target.value)} type="date" value={returnDate} />
                      </label>
                    </div>
                    <div className="rental-return-lines">
                      {selected.items.filter((item) => rentalRemainingQty(item) > 0).map((item) => {
                        const draft = returnDraft[item.id]
                        return (
                          <div className="rental-return-line" key={item.id}>
                            <div className="rental-return-product">
                              <strong>{item.productName}</strong>
                              <small>Còn {rentalRemainingQty(item)} {item.unit}</small>
                            </div>
                            <label>
                              <span>SL trả</span>
                              <input
                                max={rentalRemainingQty(item)}
                                min="0"
                                onChange={(event) => setReturnDraft((state) => ({
                                  ...state,
                                  [item.id]: { ...state[item.id], qty: event.target.value },
                                }))}
                                step="1"
                                type="number"
                                value={draft?.qty ?? '0'}
                              />
                            </label>
                            <label>
                              <span>Tình trạng</span>
                              <select
                                onChange={(event) => setReturnDraft((state) => ({
                                  ...state,
                                  [item.id]: { ...state[item.id], condition: event.target.value as RentalItemCondition },
                                }))}
                                value={draft?.condition ?? 'GOOD'}
                              >
                                <option value="GOOD">Tốt</option>
                                <option value="DAMAGED">Hư hỏng</option>
                              </select>
                            </label>
                            {item.hasSerial && (
                              <label className="rental-return-serials">
                                <span>Serial trả</span>
                                <textarea
                                  onChange={(event) => setReturnDraft((state) => ({
                                    ...state,
                                    [item.id]: { ...state[item.id], serialText: event.target.value },
                                  }))}
                                  rows={2}
                                  value={draft?.serialText ?? ''}
                                />
                              </label>
                            )}
                          </div>
                        )
                      })}
                    </div>
                    <div className="rental-return-meta">
                      <label>
                        <span>Tiền phạt ghi nhận</span>
                        <input min="0" onChange={(event) => setPenaltyAmount(event.target.value)} step="0.01" type="number" value={penaltyAmount} />
                      </label>
                      <label>
                        <span>Khấu trừ tiền cọc</span>
                        <input max={depositRemaining} min="0" onChange={(event) => setDepositDeducted(event.target.value)} step="0.01" type="number" value={depositDeducted} />
                      </label>
                    </div>
                    <p className="rental-policy-note">Tiền phạt chưa được tự tính vì chính sách phí phạt cần được xác nhận.</p>
                    <label className="rental-return-note">
                      <span>Ghi chú tình trạng</span>
                      <textarea maxLength={2000} onChange={(event) => setReturnNote(event.target.value)} rows={2} value={returnNote} />
                    </label>
                    {formError && <p className="rental-form-error" role="alert">{formError}</p>}
                    <div className="rental-return-actions">
                      <button className="rental-button rental-button-secondary" onClick={() => setReturning(false)} type="button">Quay lại chi tiết</button>
                      <button className="rental-button rental-button-primary" type="submit">Xác nhận nhận trả</button>
                    </div>
                  </form>
                )}

                {formError && !returning && <p className="rental-form-error" role="alert">{formError}</p>}
                {!returning && (
                  <div className="rental-detail-actions">
                    <button className="rental-button rental-button-secondary" onClick={() => setSelectedId(null)} type="button">Đóng</button>
                    {rentalStatus(selected) === 'ACTIVE' && selected.items.every((item) => item.returnedQty === 0) && (
                      <button className="rental-button rental-button-danger" onClick={() => cancelContract(selected)} type="button">Hủy hợp đồng</button>
                    )}
                    {!['RETURNED', 'CANCELLED'].includes(rentalStatus(selected)) && (
                      <button className="rental-button rental-button-primary" onClick={() => openReturn(selected)} type="button">Nhận trả</button>
                    )}
                  </div>
                )}
              </div>
            </section>
          </div>
        )}
      </div>
    </AppShell>
  )
}

export default RentalPage
