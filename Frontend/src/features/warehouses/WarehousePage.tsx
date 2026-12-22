import { useMemo, useState } from 'react'
import type { FormEvent } from 'react'
import { AppShell } from '../../components/AppShell'
import { useExportStore } from '../exports/exportStore'
import { useHoldStore } from '../holds/holdStore'
import { useReceiptStore } from '../receipts/receiptStore'
import { useRentalStore } from '../rentals/rentalStore'
import { useStocktakeStore } from '../stocktakes/stocktakeStore'
import { useTransferStore } from '../transfers/transferStore'
import {
  useWarehouseStore,
  warehouseStatusLabel,
  warehouseTypeLabel,
} from './warehouseStore'
import type { Warehouse, WarehouseInput, WarehouseStatus, WarehouseType } from './warehouseStore'
import './WarehousePage.css'

type WarehouseForm = {
  code: string
  name: string
  type: WarehouseType
  address: string
  province: string
  phone: string
  email: string
  managerUserId: string
  color: string
  note: string
}

const blankForm: WarehouseForm = {
  code: '',
  name: '',
  type: 'BRANCH',
  address: '',
  province: '',
  phone: '',
  email: '',
  managerUserId: '',
  color: '#315ED2',
  note: '',
}
const money = (value: number | null) => value === null ? '—' : `${value.toLocaleString('vi-VN')} đ`

function WarehousePage() {
  const warehouses = useWarehouseStore((state) => state.warehouses)
  const create = useWarehouseStore((state) => state.create)
  const update = useWarehouseStore((state) => state.update)
  const setDefault = useWarehouseStore((state) => state.setDefault)
  const changeStatus = useWarehouseStore((state) => state.changeStatus)
  const [query, setQuery] = useState('')
  const [typeFilter, setTypeFilter] = useState<WarehouseType | ''>('')
  const [statusFilter, setStatusFilter] = useState<WarehouseStatus | ''>('')
  const [editing, setEditing] = useState<Warehouse | null>(null)
  const [creating, setCreating] = useState(false)
  const [form, setForm] = useState<WarehouseForm>(blankForm)
  const [formError, setFormError] = useState('')
  const [feedback, setFeedback] = useState('')

  const filtered = useMemo(() => {
    const needle = query.trim().toLocaleLowerCase('vi')
    return warehouses.filter((warehouse) => {
      const searchable = `${warehouse.code} ${warehouse.name} ${warehouse.address} ${warehouse.province}`.toLocaleLowerCase('vi')
      return searchable.includes(needle) &&
        (!typeFilter || warehouse.type === typeFilter) &&
        (!statusFilter || warehouse.status === statusFilter)
    })
  }, [query, statusFilter, typeFilter, warehouses])

  const activeCount = warehouses.filter((warehouse) => warehouse.status === 'ACTIVE').length
  const suspendedCount = warehouses.filter((warehouse) => warehouse.status === 'SUSPENDED').length
  const defaultWarehouse = warehouses.find((warehouse) => warehouse.isDefault)

  function openCreate() {
    setEditing(null)
    setForm({ ...blankForm })
    setFormError('')
    setCreating(true)
  }

  function openEdit(warehouse: Warehouse) {
    setEditing(warehouse)
    setForm({
      code: warehouse.code,
      name: warehouse.name,
      type: warehouse.type,
      address: warehouse.address,
      province: warehouse.province,
      phone: warehouse.phone,
      email: warehouse.email,
      managerUserId: warehouse.managerUserId === null ? '' : String(warehouse.managerUserId),
      color: warehouse.color,
      note: warehouse.note,
    })
    setFormError('')
    setCreating(true)
  }

  function inputFromForm(): WarehouseInput | null {
    if (form.managerUserId && (!/^\d+$/.test(form.managerUserId) || Number(form.managerUserId) < 1)) {
      setFormError('ID thủ kho phụ trách phải là số nguyên dương.')
      return null
    }
    return {
      ...form,
      managerUserId: form.managerUserId ? Number(form.managerUserId) : null,
    }
  }

  function submitForm(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setFormError('')
    const input = inputFromForm()
    if (!input) return
    if (editing) {
      const error = update(editing.id, input)
      if (error) {
        setFormError(error)
        return
      }
      setFeedback(`Đã cập nhật thông tin kho ${editing.code}.`)
    } else {
      const result = create(input)
      if (result.error || !result.warehouse) {
        setFormError(result.error ?? 'Không thể tạo kho.')
        return
      }
      setFeedback(`Đã tạo kho ${result.warehouse.code}.`)
    }
    setCreating(false)
  }

  function blockersForWarehouse(id: number) {
    const blockers: { type: 'STOCK_REMAINING' | 'IN_TRANSIT' | 'OPEN_DOCUMENTS' | 'ACTIVE_HOLDS' | 'ACTIVE_RENTALS'; count: number; message: string }[] = []
    blockers.push({
      type: 'STOCK_REMAINING',
      count: 1,
      message: 'Tồn kho thực chưa thể xác minh trong dữ liệu mẫu',
    })
    const activeHolds = useHoldStore.getState().holds.filter((item) => item.warehouseId === id && item.status === 'ACTIVE').length
    if (activeHolds) blockers.push({ type: 'ACTIVE_HOLDS', count: activeHolds, message: `Còn ${activeHolds} lượt giữ hàng` })

    const activeRentals = useRentalStore.getState().contracts
      .filter((item) => item.warehouseId === id && !['RETURNED', 'CANCELLED'].includes(item.status))
      .length
    if (activeRentals) blockers.push({ type: 'ACTIVE_RENTALS', count: activeRentals, message: `Còn ${activeRentals} hợp đồng thuê/mượn chưa trả` })

    const transfers = useTransferStore.getState().transfers
      .filter((item) => (item.fromWarehouseId === id || item.toWarehouseId === id) &&
        ['DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'IN_TRANSIT'].includes(item.status))
    const inTransit = transfers.filter((item) => item.status === 'IN_TRANSIT').length
    if (inTransit) blockers.push({ type: 'IN_TRANSIT', count: inTransit, message: `Còn ${inTransit} phiếu chuyển đang vận chuyển` })

    const openReceipts = useReceiptStore.getState().receipts
      .filter((item) => item.warehouseId === id && item.status === 'DRAFT').length
    const openExports = useExportStore.getState().slips
      .filter((item) => item.warehouseId === id && ['PENDING', 'CONFIRMED'].includes(item.status)).length
    const openStocktakes = useStocktakeStore.getState().stocktakes
      .filter((item) => item.warehouseId === id && ['DRAFT', 'COUNTING', 'PENDING_APPROVAL'].includes(item.status)).length
    const openDocuments = openReceipts + openExports + openStocktakes + transfers.length
    if (openDocuments) blockers.push({ type: 'OPEN_DOCUMENTS', count: openDocuments, message: `Còn ${openDocuments} chứng từ chưa hoàn tất` })
    return blockers
  }

  function toggleStatus(warehouse: Warehouse) {
    const nextStatus: WarehouseStatus = warehouse.status === 'ACTIVE' ? 'SUSPENDED' : 'ACTIVE'
    if (nextStatus !== 'ACTIVE' && warehouse.isDefault) {
      setFeedback('Không thể tạm ngưng kho mặc định. Hãy đặt kho khác làm mặc định trước.')
      return
    }
    const error = changeStatus(warehouse.id, nextStatus)
    if (error) {
      setFeedback(error)
      return
    }
    setFeedback(`Đã đổi trạng thái kho ${warehouse.code} thành ${warehouseStatusLabel(nextStatus)}.`)
  }

  function closeWarehouse(warehouse: Warehouse) {
    if (warehouse.isDefault) {
      setFeedback('Không thể ngừng kho mặc định. Hãy đặt kho khác làm mặc định trước.')
      return
    }
    const blockers = blockersForWarehouse(warehouse.id)
    const error = changeStatus(warehouse.id, 'CLOSED', blockers)
    if (error) {
      setFeedback(error)
      return
    }
    setFeedback(`Đã ngừng hoạt động kho ${warehouse.code}.`)
  }

  function makeDefault(warehouse: Warehouse) {
    const error = setDefault(warehouse.id)
    if (error) {
      setFeedback(error)
      return
    }
    setFeedback(`Đã đặt ${warehouse.code} làm kho mặc định.`)
  }

  const typeOptions: [WarehouseType | '', string][] = [
    ['', 'Tất cả loại kho'],
    ['MAIN', 'Kho chính'],
    ['BRANCH', 'Kho chi nhánh'],
    ['WARRANTY', 'Kho bảo hành'],
    ['DAMAGED', 'Kho hàng hỏng'],
  ]
  const statusOptions: [WarehouseStatus | '', string][] = [
    ['', 'Tất cả trạng thái'],
    ['ACTIVE', 'Đang hoạt động'],
    ['SUSPENDED', 'Tạm ngưng'],
    ['CLOSED', 'Đã ngừng'],
  ]

  return (
    <AppShell activePath="/warehouses">
      <div className="warehouse-page">
        <div className="warehouse-title-row">
          <div>
            <p className="warehouse-breadcrumb">Trang chủ / Danh mục / Danh mục kho</p>
            <h1>Danh mục kho</h1>
          </div>
          <button className="warehouse-button warehouse-button-primary" onClick={openCreate} type="button">
            <span aria-hidden="true">＋</span> Thêm kho
          </button>
        </div>

        <div className="warehouse-summary-grid">
          <article><span>Tổng số kho</span><strong>{warehouses.length}</strong><small>Kho trong danh mục mẫu</small></article>
          <article><span>Đang hoạt động</span><strong>{activeCount}</strong><small>Có thể chọn cho nghiệp vụ</small></article>
          <article><span>Tạm ngưng</span><strong>{suspendedCount}</strong><small>Không hiển thị trong lựa chọn kho mới</small></article>
          <article><span>Kho mặc định</span><strong>{defaultWarehouse?.code ?? 'Chưa đặt'}</strong><small>{defaultWarehouse?.name ?? 'Cần chọn một kho đang hoạt động'}</small></article>
        </div>

        <section aria-label="Bộ lọc kho" className="warehouse-filter-card">
          <label className="warehouse-search">
            <span aria-hidden="true">⌕</span>
            <input aria-label="Tìm mã, tên hoặc địa chỉ kho" onChange={(event) => setQuery(event.target.value)} placeholder="Tìm mã, tên, địa chỉ kho…" value={query} />
          </label>
          <select aria-label="Lọc loại kho" onChange={(event) => setTypeFilter(event.target.value as WarehouseType | '')} value={typeFilter}>
            {typeOptions.map(([value, label]) => <option key={value || 'all'} value={value}>{label}</option>)}
          </select>
          <select aria-label="Lọc trạng thái kho" onChange={(event) => setStatusFilter(event.target.value as WarehouseStatus | '')} value={statusFilter}>
            {statusOptions.map(([value, label]) => <option key={value || 'all'} value={value}>{label}</option>)}
          </select>
          <button className="warehouse-button warehouse-button-secondary" onClick={() => {
            setQuery('')
            setTypeFilter('')
            setStatusFilter('')
          }} type="button">Xóa lọc</button>
        </section>

        <section className="warehouse-card">
          <div className="warehouse-card-heading">
            <div><h2>Danh sách kho</h2><p>Thông tin kho, trạng thái và thiết lập mặc định.</p></div>
            <span className="warehouse-sample-label">Dữ liệu mẫu · chưa nối API</span>
          </div>
          <div className="warehouse-table-scroll">
            <table className="warehouse-table">
              <thead><tr><th>Mã kho</th><th>Tên kho / địa chỉ</th><th>Loại</th><th>Tồn kho</th><th>Giá trị tồn</th><th>Trạng thái</th><th>Thiết lập</th><th /></tr></thead>
              <tbody>
                {filtered.map((warehouse) => (
                  <tr key={warehouse.id}>
                    <td><span className="warehouse-code"><i style={{ backgroundColor: warehouse.color || '#98A2B3' }} />{warehouse.code}</span></td>
                    <td><strong>{warehouse.name}</strong><small>{warehouse.address}{warehouse.province ? `, ${warehouse.province}` : ''}</small></td>
                    <td>{warehouseTypeLabel(warehouse.type)}</td>
                    <td>{warehouse.totalQty === null ? '—' : warehouse.totalQty.toLocaleString('vi-VN')}</td>
                    <td>{money(warehouse.stockValue)}</td>
                    <td><span className={`warehouse-status status-${warehouse.status.toLowerCase()}`}>{warehouseStatusLabel(warehouse.status)}</span></td>
                    <td>
                      <div className="warehouse-tags">
                        {warehouse.isDefault && <span className="warehouse-tag">Mặc định</span>}
                        {warehouse.isStocktakeLocked && <span className="warehouse-tag warehouse-tag-warning">Đang kiểm kê</span>}
                      </div>
                    </td>
                    <td>
                      <div className="warehouse-row-actions">
                        <button className="warehouse-row-action" onClick={() => openEdit(warehouse)} type="button">Sửa</button>
                        {!warehouse.isDefault && warehouse.status === 'ACTIVE' && (
                          <button className="warehouse-row-action" onClick={() => makeDefault(warehouse)} type="button">Đặt mặc định</button>
                        )}
                        {warehouse.status !== 'CLOSED' && (
                          <button className="warehouse-row-action" onClick={() => toggleStatus(warehouse)} type="button">
                            {warehouse.status === 'ACTIVE' ? 'Tạm ngưng' : 'Kích hoạt'}
                          </button>
                        )}
                        {warehouse.status !== 'CLOSED' && !warehouse.isDefault && (
                          <button className="warehouse-row-action warehouse-row-action-danger" onClick={() => closeWarehouse(warehouse)} type="button">Ngừng hẳn</button>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
                {filtered.length === 0 && <tr><td className="warehouse-empty" colSpan={8}>Không có kho phù hợp.</td></tr>}
              </tbody>
            </table>
          </div>
          <div className="warehouse-footer">Hiển thị {filtered.length ? 1 : 0}–{filtered.length} trong {filtered.length} kho</div>
        </section>

        <p className="warehouse-warning">
          Màn này dùng dữ liệu mẫu. Tồn kho và giá trị tồn chưa có API tổng hợp; ngừng hẳn kho luôn bị chặn khi chưa xác minh tồn thực và chứng từ liên quan.
        </p>

        {feedback && <div className="warehouse-feedback" role="status">{feedback}<button aria-label="Đóng thông báo" onClick={() => setFeedback('')} type="button">×</button></div>}

        {creating && (
          <div className="warehouse-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) setCreating(false)
          }}>
            <section aria-labelledby="warehouse-form-title" aria-modal="true" className="warehouse-modal" role="dialog">
              <header className="warehouse-modal-header">
                <div>
                  <p>{editing ? 'Cập nhật danh mục' : 'Danh mục kho'}</p>
                  <h2 id="warehouse-form-title">{editing ? `Sửa kho ${editing.code}` : 'Thêm kho mới'}</h2>
                </div>
                <button aria-label="Đóng" className="warehouse-close-button" onClick={() => setCreating(false)} type="button">×</button>
              </header>
              <form className="warehouse-form" onSubmit={submitForm}>
                <label>
                  <span>Mã kho <b>*</b></span>
                  <input autoFocus={!editing} maxLength={20} onChange={(event) => setForm((current) => ({ ...current, code: event.target.value }))} readOnly={Boolean(editing)} value={form.code} />
                </label>
                <label>
                  <span>Tên kho <b>*</b></span>
                  <input maxLength={100} onChange={(event) => setForm((current) => ({ ...current, name: event.target.value }))} value={form.name} />
                </label>
                <label>
                  <span>Loại kho <b>*</b></span>
                  <select onChange={(event) => setForm((current) => ({ ...current, type: event.target.value as WarehouseType }))} value={form.type}>
                    {typeOptions.filter(([value]) => value).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
                  </select>
                </label>
                <label>
                  <span>Tỉnh / thành phố</span>
                  <input maxLength={100} onChange={(event) => setForm((current) => ({ ...current, province: event.target.value }))} value={form.province} />
                </label>
                <label className="warehouse-form-full">
                  <span>Địa chỉ <b>*</b></span>
                  <input maxLength={255} onChange={(event) => setForm((current) => ({ ...current, address: event.target.value }))} value={form.address} />
                </label>
                <label>
                  <span>Số điện thoại</span>
                  <input maxLength={20} onChange={(event) => setForm((current) => ({ ...current, phone: event.target.value }))} value={form.phone} />
                </label>
                <label>
                  <span>Email</span>
                  <input maxLength={100} onChange={(event) => setForm((current) => ({ ...current, email: event.target.value }))} type="email" value={form.email} />
                </label>
                <label>
                  <span>ID thủ kho phụ trách</span>
                  <input min="1" onChange={(event) => setForm((current) => ({ ...current, managerUserId: event.target.value }))} step="1" type="number" value={form.managerUserId} />
                </label>
                <label>
                  <span>Màu nhận diện</span>
                  <input onChange={(event) => setForm((current) => ({ ...current, color: event.target.value }))} type="color" value={/^#[0-9a-fA-F]{6}$/.test(form.color) ? form.color : '#315ED2'} />
                </label>
                <label className="warehouse-form-full">
                  <span>Ghi chú</span>
                  <textarea onChange={(event) => setForm((current) => ({ ...current, note: event.target.value }))} rows={3} value={form.note} />
                </label>
                {editing && <p className="warehouse-info-note warehouse-form-full">Mã kho không thể đổi vì đã được dùng trong chứng từ. Trạng thái và kho mặc định chỉnh từ danh sách.</p>}
                <p className="warehouse-info-note warehouse-form-full">Chưa có danh sách người dùng/thủ kho để chọn theo tên; hiện nhập ID thủ kho nếu đã biết.</p>
                {formError && <p className="warehouse-error" role="alert">{formError}</p>}
                <footer className="warehouse-modal-actions">
                  <button className="warehouse-button warehouse-button-secondary" onClick={() => setCreating(false)} type="button">Hủy</button>
                  <button className="warehouse-button warehouse-button-primary" type="submit">{editing ? 'Lưu thay đổi' : 'Tạo kho'}</button>
                </footer>
              </form>
            </section>
          </div>
        )}
      </div>
    </AppShell>
  )
}

export default WarehousePage
