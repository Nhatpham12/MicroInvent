import { useEffect, useMemo, useState } from 'react'
import type { FormEvent } from 'react'
import { AppShell } from '../../components/AppShell'
import '../inventory/stockAvailabilityBootstrap'
import { getWarehouseTransactionLock } from '../stocktakes/stocktakeStore'
import { useWarehouseStore } from '../warehouses/warehouseStore'
import {
  holdAvailable,
  holdCustomers,
  holdProducts,
  holdReferenceLabel,
  holdStatusLabel,
  useHoldStore,
} from './holdStore'
import type { Hold, HoldStatus } from './holdStore'
import './HoldPage.css'

type StatusFilter = 'ALL' | HoldStatus

const money = (value: number) => value.toLocaleString('vi-VN')

function localDateTimeValue(date: Date) {
  const adjusted = new Date(date.getTime() - date.getTimezoneOffset() * 60_000)
  return adjusted.toISOString().slice(0, 16)
}

function dateTime(value: string | null) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? '—'
    : date.toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })
}

function getDefaultExtension(value: string | null) {
  const now = new Date()
  const expiry = value ? new Date(value) : null
  const target = expiry && expiry.getTime() > now.getTime() ? expiry : now
  target.setDate(target.getDate() + 1)
  return localDateTimeValue(target)
}

function isExpiring(value: string | null, now: number) {
  if (!value) return false
  const hours = (new Date(value).getTime() - now) / 3_600_000
  return hours >= 0 && hours <= 24
}

function HoldPage() {
  const [now] = useState(() => Date.now())
  const holds = useHoldStore((state) => state.holds)
  const warehouseRecords = useWarehouseStore((state) => state.warehouses)
  const activeWarehouses = warehouseRecords.filter((item) => item.status === 'ACTIVE')
  const defaultWarehouseId = warehouseRecords.find((item) => item.isDefault && item.status === 'ACTIVE')?.id ??
    activeWarehouses[0]?.id ?? 0
  const refreshExpired = useHoldStore((state) => state.refreshExpired)
  const release = useHoldStore((state) => state.release)
  const extend = useHoldStore((state) => state.extend)
  const create = useHoldStore((state) => state.create)
  const [query, setQuery] = useState('')
  const [warehouseId, setWarehouseId] = useState('')
  const [referenceType, setReferenceType] = useState('')
  const [status, setStatus] = useState<StatusFilter>('ALL')
  const [creating, setCreating] = useState(false)
  const [extending, setExtending] = useState<Hold | null>(null)
  const [feedback, setFeedback] = useState('')
  const [formError, setFormError] = useState('')
  const [productId, setProductId] = useState(holdProducts[0].id)
  const [formWarehouseId, setFormWarehouseId] = useState(defaultWarehouseId)
  const [customerId, setCustomerId] = useState('')
  const [qty, setQty] = useState('1')
  const [serialInput, setSerialInput] = useState('')
  const [expiresAt, setExpiresAt] = useState('')
  const [extendedUntil, setExtendedUntil] = useState('')

  useEffect(() => {
    refreshExpired()
    const timer = window.setInterval(refreshExpired, 30_000)
    return () => window.clearInterval(timer)
  }, [refreshExpired])

  const rows = useMemo(() => {
    const needle = query.trim().toLocaleLowerCase('vi')
    return holds.filter((hold) => {
      const product = holdProducts.find((item) => item.id === hold.productId)
      const warehouse = warehouseRecords.find((item) => item.id === hold.warehouseId)
      const text = [
        product?.code ?? '',
        product?.name ?? '',
        hold.customerName,
        hold.serial,
        String(hold.id),
      ].join(' ').toLocaleLowerCase('vi')
      return (!needle || text.includes(needle)) &&
        (!warehouseId || String(hold.warehouseId) === warehouseId) &&
        (!referenceType || hold.refType === referenceType) &&
        (status === 'ALL' || hold.status === status) &&
        Boolean(warehouse)
    })
  }, [holds, query, referenceType, status, warehouseId, warehouseRecords])

  function openCreate() {
    setFormError('')
    setFeedback('')
    setProductId(holdProducts[0].id)
    setFormWarehouseId(defaultWarehouseId)
    setCustomerId('')
    setQty('1')
    setSerialInput('')
    setExpiresAt('')
    setCreating(true)
  }

  function saveHold(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setFormError('')
    const product = holdProducts.find((item) => item.id === productId)
    const quantity = Number(qty)
    const serials = serialInput.split(/[\n,]+/).map((serial) => serial.trim()).filter(Boolean)
    const normalized = new Set<string>()
    if (!product) {
      setFormError('Vui lòng chọn sản phẩm hợp lệ.')
      return
    }
    if (!Number.isInteger(quantity) || quantity < 1 || quantity > 2_147_483_647) {
      setFormError('Số lượng phải là số nguyên dương hợp lệ.')
      return
    }
    if (product.hasSerial && serials.length !== quantity) {
      setFormError('Số serial phải khớp với số lượng giữ.')
      return
    }
    if (!product.hasSerial && serials.length) {
      setFormError('Sản phẩm này không quản lý theo serial.')
      return
    }
    if (serials.some((serial) => {
      const key = serial.toLocaleLowerCase()
      if (normalized.has(key)) return true
      normalized.add(key)
      return false
    })) {
      setFormError('Danh sách serial có giá trị trùng.')
      return
    }
    if (expiresAt && new Date(expiresAt).getTime() <= Date.now()) {
      setFormError('Hạn giữ phải sau thời điểm hiện tại.')
      return
    }
    const customer = holdCustomers.find((item) => item.id === Number(customerId))
    const result = create({
      productId,
      warehouseId: formWarehouseId,
      qty: quantity,
      serials,
      customerId: customer?.id ?? null,
      customerName: customer?.name ?? '',
      expiresAt: expiresAt || null,
    })
    if (result.error) {
      setFormError(result.error)
      return
    }
    setCreating(false)
    setFeedback(`Đã tạo lượt giữ hàng cho ${product.name}.`)
  }

  function releaseHold(hold: Hold) {
    const product = holdProducts.find((item) => item.id === hold.productId)
    if (!window.confirm(`Nhả ${hold.qty} ${product?.unit ?? 'đơn vị'} ${product?.name ?? 'sản phẩm'} đang giữ cho ${hold.customerName || 'khách hàng'}?`)) return
    const error = release(hold.id)
    if (error) {
      setFeedback(error)
      return
    }
    setFeedback('Đã nhả lượt giữ hàng.')
  }

  function openExtend(hold: Hold) {
    setFormError('')
    setExtendedUntil(getDefaultExtension(hold.expiresAt))
    setExtending(hold)
  }

  function saveExtension(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!extending) return
    setFormError('')
    const error = extend(extending.id, extendedUntil)
    if (error) {
      setFormError(error)
      return
    }
    setExtending(null)
    setFeedback('Đã gia hạn giữ hàng.')
  }

  const selectedProduct = holdProducts.find((item) => item.id === productId)
  const available = selectedProduct
    ? holdAvailable(holds, selectedProduct.id, formWarehouseId)
    : 0
  const warehouseLocked = Boolean(getWarehouseTransactionLock(formWarehouseId))

  return (
    <AppShell activePath="/holds">
      <div className="hold-page">
        <div className="hold-title-row">
          <div>
            <p className="hold-breadcrumb">Trang chủ / Nghiệp vụ / Giữ hàng</p>
            <h1>Giữ hàng</h1>
          </div>
          <button className="hold-button hold-button-primary" onClick={openCreate} type="button">
            <span aria-hidden="true">＋</span> Giữ hàng
          </button>
        </div>

        <section className="hold-filter-card" aria-label="Bộ lọc giữ hàng">
          <label className="hold-search">
            <span aria-hidden="true">⌕</span>
            <input
              aria-label="Tìm sản phẩm, serial hoặc khách hàng"
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Tìm sản phẩm, serial, khách hàng…"
              value={query}
            />
          </label>
          <select aria-label="Kho" onChange={(event) => setWarehouseId(event.target.value)} value={warehouseId}>
            <option value="">Tất cả kho</option>
            {warehouseRecords.map((item) => <option key={item.id} value={item.id}>{item.code} – {item.name}</option>)}
          </select>
          <select aria-label="Loại lượt giữ" onChange={(event) => setReferenceType(event.target.value)} value={referenceType}>
            <option value="">Mọi nguồn giữ</option>
            <option value="MANUAL">Thủ công</option>
            <option value="EXPORT_SLIP">Phiếu xuất</option>
            <option value="TRANSFER">Chuyển kho</option>
            <option value="RENTAL">Thuê / mượn</option>
          </select>
          <button className="hold-button hold-button-secondary" onClick={() => {
            setQuery('')
            setWarehouseId('')
            setReferenceType('')
            setStatus('ALL')
          }} type="button">Xóa lọc</button>
        </section>

        <section className="hold-card">
          <div className="hold-tabs" role="tablist" aria-label="Lọc trạng thái lượt giữ">
            {([
              ['ALL', 'Tất cả'],
              ['ACTIVE', 'Đang giữ'],
              ['RELEASED', 'Đã nhả'],
              ['CONSUMED', 'Đã dùng'],
              ['EXPIRED', 'Hết hạn'],
            ] as const).map(([value, label]) => (
              <button
                aria-selected={status === value}
                className={status === value ? 'is-active' : ''}
                key={value}
                onClick={() => setStatus(value)}
                role="tab"
                type="button"
              >
                {label}
              </button>
            ))}
          </div>
          <div className="hold-table-scroll">
            <table className="hold-table">
              <thead>
                <tr>
                  <th>Sản phẩm</th><th>Kho</th><th>SL</th><th>Khách hàng</th>
                  <th>Người giữ</th><th>Nguồn</th><th>Hết hạn</th><th>Trạng thái</th><th>Thao tác</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((hold) => {
                  const product = holdProducts.find((item) => item.id === hold.productId)
                  const warehouse = warehouseRecords.find((item) => item.id === hold.warehouseId)
                  const activeManual = hold.status === 'ACTIVE' && hold.refType === 'MANUAL'
                  return (
                    <tr key={hold.id}>
                      <td>
                        <strong>{product?.name ?? 'Sản phẩm không tồn tại'}</strong>
                        <small>{product?.code ?? '—'}{hold.serial ? ` · Serial ${hold.serial}` : ''}</small>
                      </td>
                      <td>{warehouse?.code ?? '—'}</td>
                      <td>{hold.qty} {product?.unit ?? ''}</td>
                      <td>{hold.customerName || '—'}</td>
                      <td>{hold.heldByName}</td>
                      <td>{holdReferenceLabel(hold.refType)}{hold.refId ? ` #${hold.refId}` : ''}</td>
                      <td className={isExpiring(hold.expiresAt, now) ? 'hold-expiring' : ''}>
                        {dateTime(hold.expiresAt)}
                        {isExpiring(hold.expiresAt, now) && <small>Sắp hết hạn</small>}
                      </td>
                      <td><span className={`hold-status status-${hold.status.toLowerCase()}`}>{holdStatusLabel(hold.status)}</span></td>
                      <td>
                        {activeManual ? (
                          <div className="hold-row-actions">
                            <button className="hold-text-button" onClick={() => openExtend(hold)} type="button">Gia hạn</button>
                            <button className="hold-text-button hold-release-button" onClick={() => releaseHold(hold)} type="button">Nhả</button>
                          </div>
                        ) : <span className="hold-no-action">—</span>}
                      </td>
                    </tr>
                  )
                })}
                {rows.length === 0 && <tr><td className="hold-no-results" colSpan={9}>Không có lượt giữ phù hợp.</td></tr>}
              </tbody>
            </table>
          </div>
          <div className="hold-footer">
            <span>Hiển thị {rows.length ? 1 : 0}–{rows.length} trong {rows.length} lượt giữ</span>
            <span className="hold-mock-note">Dữ liệu mẫu · chưa nối API</span>
          </div>
        </section>

        {feedback && (
          <div className="hold-feedback" role="status">
            {feedback}
            <button aria-label="Đóng thông báo" onClick={() => setFeedback('')} type="button">×</button>
          </div>
        )}

        {creating && (
          <div className="hold-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) setCreating(false)
          }}>
            <section aria-labelledby="hold-create-title" aria-modal="true" className="hold-modal" role="dialog">
              <header className="hold-modal-header">
                <div>
                  <h2 id="hold-create-title">Giữ hàng cho khách</h2>
                  <p>Hàng được trừ khỏi tồn khả dụng trong thời hạn giữ.</p>
                </div>
                <button aria-label="Đóng" className="hold-close-button" onClick={() => setCreating(false)} type="button">×</button>
              </header>
              <form className="hold-modal-form" onSubmit={saveHold}>
                <label>
                  <span>Kho <b>*</b></span>
                  <select onChange={(event) => setFormWarehouseId(Number(event.target.value))} value={formWarehouseId}>
                    {activeWarehouses.map((item) => <option key={item.id} value={item.id}>{item.code} – {item.name}</option>)}
                  </select>
                </label>
                {warehouseLocked && (
                  <p className="hold-form-error" role="alert">Kho đang khóa giao dịch để kiểm kê. Không thể tạo lượt giữ mới.</p>
                )}
                <label>
                  <span>Sản phẩm <b>*</b></span>
                  <select onChange={(event) => {
                    setProductId(Number(event.target.value))
                    setSerialInput('')
                  }} value={productId}>
                    {holdProducts.map((item) => <option key={item.id} value={item.id}>{item.code} – {item.name}</option>)}
                  </select>
                </label>
                <label>
                  <span>Khách hàng</span>
                  <select onChange={(event) => setCustomerId(event.target.value)} value={customerId}>
                    <option value="">Chọn khách hàng</option>
                    {holdCustomers.map((item) => <option key={item.id} value={item.id}>{item.name}</option>)}
                  </select>
                </label>
                <label>
                  <span>Số lượng <b>*</b></span>
                  <input max="2147483647" min="1" onChange={(event) => setQty(event.target.value)} step="1" type="number" value={qty} />
                  <small>Còn có thể giữ: {money(available)} {selectedProduct?.unit ?? ''}</small>
                </label>
                {selectedProduct?.hasSerial && (
                  <label className="hold-modal-full">
                    <span>Serial <b>*</b></span>
                    <textarea
                      onChange={(event) => setSerialInput(event.target.value)}
                      placeholder="Mỗi serial một dòng hoặc cách nhau bằng dấu phẩy"
                      rows={3}
                      value={serialInput}
                    />
                    <small>Nhập đúng {qty || 0} serial; mỗi serial tạo một lượt giữ riêng.</small>
                  </label>
                )}
                <label>
                  <span>Hạn giữ đến</span>
                  <input min={localDateTimeValue(new Date(now))} onChange={(event) => setExpiresAt(event.target.value)} type="datetime-local" value={expiresAt} />
                  <small>Để trống sẽ dùng hạn mặc định 3 ngày.</small>
                </label>
                {formError && <p className="hold-form-error" role="alert">{formError}</p>}
                <footer className="hold-modal-actions">
                  <button className="hold-button hold-button-secondary" onClick={() => setCreating(false)} type="button">Hủy</button>
                  <button className="hold-button hold-button-primary" disabled={warehouseLocked} type="submit">Xác nhận giữ hàng</button>
                </footer>
              </form>
            </section>
          </div>
        )}

        {extending && (
          <div className="hold-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) setExtending(null)
          }}>
            <section aria-labelledby="hold-extend-title" aria-modal="true" className="hold-modal hold-extend-modal" role="dialog">
              <header className="hold-modal-header">
                <div>
                  <h2 id="hold-extend-title">Gia hạn giữ hàng</h2>
                  <p>Hạn mới phải sau hạn hiện tại: {dateTime(extending.expiresAt)}.</p>
                </div>
                <button aria-label="Đóng" className="hold-close-button" onClick={() => setExtending(null)} type="button">×</button>
              </header>
              <form className="hold-modal-form" onSubmit={saveExtension}>
                <label>
                  <span>Hạn giữ mới <b>*</b></span>
                  <input
                    min={localDateTimeValue(new Date(Math.max(now, extending.expiresAt ? new Date(extending.expiresAt).getTime() + 60_000 : now)))}
                    onChange={(event) => setExtendedUntil(event.target.value)}
                    required
                    type="datetime-local"
                    value={extendedUntil}
                  />
                </label>
                {formError && <p className="hold-form-error" role="alert">{formError}</p>}
                <footer className="hold-modal-actions">
                  <button className="hold-button hold-button-secondary" onClick={() => setExtending(null)} type="button">Hủy</button>
                  <button className="hold-button hold-button-primary" type="submit">Lưu hạn mới</button>
                </footer>
              </form>
            </section>
          </div>
        )}
      </div>
    </AppShell>
  )
}

export default HoldPage
