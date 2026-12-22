import { useCallback, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { useParams } from 'react-router-dom'
import { deleteRow, fetchGroups, getRow, listRows, saveRow } from '../../api/catalog'
import type { GroupOption, PageData } from '../../api/catalog'
import { errorMessage } from '../../api/http'
import { AppShell } from '../../components/AppShell'
import {
  catalogConfigs,
  refreshSelectedCatalogRows,
  serializeCatalogRows,
} from './catalogData'
import type { CatalogConfig, CatalogField, CatalogKind, CatalogRow, Option } from './catalogData'
import './CatalogPage.css'

const pageSize = 7
const taxCodePattern = /^\d{10}(-\d{3})?$/

function isCatalogKind(value: string | undefined): value is CatalogKind {
  return value === 'products' || value === 'groups' || value === 'suppliers' || value === 'customers'
}

function displayValue(key: string, value: string | number | boolean | null | undefined) {
  if (value === undefined || value === null || value === '') return '—'
  if (key === 'defaultPriceIn' || key === 'defaultPriceOut' || key === 'defaultRentPricePerDay') {
    return `${Number(value).toLocaleString('vi-VN')} đ`
  }
  if (key === 'hasSerial') return value ? 'Có' : 'Không'
  if (key === 'customerType') return value === 'BUSINESS' ? 'Doanh nghiệp' : 'Bán lẻ'
  if (key === 'warrantyMonths') return `${value} tháng`
  return String(value)
}

function fieldValue(field: CatalogField, row?: CatalogRow): string | boolean {
  if (!row) return field.type === 'checkbox' ? false : ''
  const value = row[field.key]
  if (typeof value === 'boolean') return value
  return value === undefined || value === null ? '' : String(value)
}

/** Các số trang hiển thị quanh trang hiện tại (tối đa 5) để thanh phân trang không dài vô hạn. */
function pageWindow(current: number, count: number): number[] {
  const start = Math.max(0, Math.min(current - 2, count - 5))
  return Array.from({ length: Math.min(5, count) }, (_, index) => start + index)
}

function useDebounced<T>(value: T, delayMs: number): T {
  const [debounced, setDebounced] = useState(value)
  useEffect(() => {
    const timer = setTimeout(() => setDebounced(value), delayMs)
    return () => clearTimeout(timer)
  }, [value, delayMs])
  return debounced
}

function CatalogPage() {
  const { kind } = useParams()
  // key={kind}: đổi loại danh mục thì reset toàn bộ bộ lọc / trang / hộp thoại.
  return isCatalogKind(kind) ? <CatalogView key={kind} kind={kind} /> : <CatalogView key="products" kind="products" />
}

function CatalogView({ kind }: { kind: CatalogKind }) {
  const config = catalogConfigs[kind]
  const [query, setQuery] = useState('')
  const keyword = useDebounced(query.trim(), 300)
  const [filters, setFilters] = useState<Record<string, string>>({})
  const [activeTab, setActiveTab] = useState('all')
  const [page, setPage] = useState(0)
  const [result, setResult] = useState<{ key: string; page?: PageData<CatalogRow>; truncated?: boolean; error?: string }>()
  const [reloadKey, setReloadKey] = useState(0)
  const [groups, setGroups] = useState<GroupOption[]>([])
  const [selectedRows, setSelectedRows] = useState<CatalogRow[]>([])
  const selectedIds = selectedRows.map((row) => row.id)
  const [dialog, setDialog] = useState<'create' | 'edit' | 'view' | null>(null)
  const [editingRow, setEditingRow] = useState<CatalogRow | undefined>()
  const [saving, setSaving] = useState(false)
  const [dialogError, setDialogError] = useState('')
  const [toast, setToast] = useState('')
  const [toastIsError, setToastIsError] = useState(false)

  // Nhóm sản phẩm cho ô lọc và form sản phẩm.
  useEffect(() => {
    if (kind !== 'products') return
    fetchGroups().then(setGroups).catch(() => setGroups([]))
  }, [kind])

  // Tải danh sách từ BFF mỗi khi từ khóa / bộ lọc / tab / trang đổi. Request cũ bị bỏ nếu đã có request mới hơn.
  // `loading` suy ra từ việc kết quả đã có khớp với bộ tham số hiện tại hay chưa (dòng cũ vẫn hiện trong lúc chờ).
  const requestKey = JSON.stringify([kind, keyword, filters, activeTab, page, reloadKey])
  const loading = result?.key !== requestKey
  useEffect(() => {
    let cancelled = false
    const params: Record<string, string | number | undefined> = { page, size: pageSize, keyword: keyword || undefined }
    for (const filter of config.filters) params[filter.key] = filters[filter.key] || undefined
    if (config.tabParam && activeTab !== 'all') params[config.tabParam] = activeTab

    listRows(kind, params)
      .then((loaded) => {
        if (cancelled) return
        setSelectedRows((current) => refreshSelectedCatalogRows(current, loaded.page.content))
        setResult({ key: requestKey, page: loaded.page, truncated: loaded.truncated })
      })
      .catch((error) => !cancelled && setResult({ key: requestKey, error: errorMessage(error) }))
    return () => {
      cancelled = true
    }
  }, [kind, config, keyword, filters, activeTab, page, requestKey])

  const reload = useCallback(() => setReloadKey((key) => key + 1), [])
  const loadError = loading ? '' : (result?.error ?? '')
  const data = result?.page
  const truncated = result?.truncated === true
  const rows = loadError ? [] : (data?.content ?? [])
  const totalElements = loadError ? 0 : (data?.totalElements ?? 0)
  const pageCount = Math.max(1, data?.totalPages ?? 1)

  function resetPaging() {
    setPage(0)
    setSelectedRows([])
  }

  function changeFilter(key: string, value: string) {
    setFilters((current) => ({ ...current, [key]: value }))
    resetPaging()
  }

  function selectTab(value: string) {
    setActiveTab(value)
    resetPaging()
  }

  function clearFilters() {
    setQuery('')
    setFilters({})
    setActiveTab('all')
    resetPaging()
  }

  function showToast(message: string, isError = false) {
    setToast(message)
    setToastIsError(isError)
  }

  async function openDialog(mode: 'create' | 'edit' | 'view', row?: CatalogRow) {
    setDialogError('')
    showToast('')
    let target = row
    // Danh sách che số tài khoản / CCCD; lấy chi tiết để có giá trị đầy đủ (nếu người dùng được phép xem).
    if (row && config.hasDetail) {
      try {
        target = await getRow(kind, row.id)
      } catch (error) {
        showToast(errorMessage(error), true)
        return
      }
    }
    setEditingRow(target)
    setDialog(mode)
  }

  function closeDialog() {
    setDialog(null)
    setEditingRow(undefined)
    setDialogError('')
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (saving) return
    const isEditing = dialog === 'edit' && editingRow
    const formData = new FormData(event.currentTarget)
    const values: Record<string, unknown> = {}

    for (const field of config.fields) {
      if (field.createOnly && isEditing) continue
      const raw = formData.get(field.key)
      if (field.type === 'checkbox') {
        values[field.key] = raw === 'on'
        continue
      }
      const value = String(raw ?? '').trim()
      if (field.required && !value) {
        setDialogError(`Vui lòng nhập ${field.label.toLocaleLowerCase('vi')}.`)
        return
      }
      if (field.type === 'email' && value && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value)) {
        setDialogError('Vui lòng nhập email hợp lệ.')
        return
      }
      if (field.type === 'number') values[field.key] = value ? Number(value) : null
      else if (field.key === 'groupId') values[field.key] = Number(value)
      // Khi tạo mới, trường trống bỏ qua (backend tự sinh mã...); khi sửa gửi '' để xóa giá trị cũ.
      else if (value || isEditing) values[field.key] = value
    }

    const problem = validate(kind, values)
    if (problem) {
      setDialogError(problem)
      return
    }

    setSaving(true)
    try {
      await saveRow(kind, isEditing ? editingRow.id : undefined, values)
      closeDialog()
      showToast(isEditing ? 'Đã cập nhật.' : 'Đã thêm mới.')
      if (!isEditing) setPage(0)
      reload()
      // Nhóm vừa thêm/sửa phải có mặt ở ô chọn nhóm của sản phẩm.
      if (kind === 'products') fetchGroups().then(setGroups).catch(() => undefined)
    } catch (error) {
      setDialogError(errorMessage(error))
    } finally {
      setSaving(false)
    }
  }

  async function remove(row: CatalogRow) {
    if (!window.confirm(`Xóa "${row.name}"? Thao tác này không hoàn tác được.`)) return
    try {
      await deleteRow(kind, row.id)
      showToast('Đã xóa.')
      setSelectedRows((current) => current.filter((selected) => selected.id !== row.id))
      // Xóa dòng cuối của trang cuối thì lùi một trang.
      if (rows.length === 1 && page > 0) setPage(page - 1)
      else reload()
    } catch (error) {
      showToast(errorMessage(error), true)
    }
  }

  function toggleRow(row: CatalogRow) {
    setSelectedRows((current) =>
      current.some((selected) => selected.id === row.id)
        ? current.filter((selected) => selected.id !== row.id)
        : [...current, row],
    )
  }

  function toggleVisibleRows() {
    const ids = new Set(rows.map((row) => row.id))
    const allSelected = rows.length > 0 && rows.every((row) => selectedIds.includes(row.id))
    setSelectedRows((current) =>
      allSelected
        ? current.filter((row) => !ids.has(row.id))
        : [...current, ...rows.filter((row) => !selectedIds.includes(row.id))],
    )
  }

  function exportSelectedRows() {
    const csv = serializeCatalogRows(config.columns, selectedRows, displayValue)
    const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8' }))
    const link = document.createElement('a')
    link.href = url
    link.download = `${kind}-selected.csv`
    document.body.append(link)
    link.click()
    link.remove()
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
    showToast(`Đã xuất ${selectedRows.length} bản ghi đã chọn.`)
  }

  function optionsOf(source: { options?: Option[]; optionsFrom?: 'groups' }): Option[] {
    if (source.optionsFrom === 'groups') return groups.map((group) => ({ value: String(group.id), label: group.name }))
    return source.options ?? []
  }

  return (
    <AppShell activePath={`/catalog/${kind}`}>
      <div className="catalog-page">
        <div className="catalog-title-row">
          <div className="catalog-title-copy">
            <p className="catalog-breadcrumb">{config.breadcrumb}</p>
            <h1>{config.title}</h1>
          </div>
          <button className="catalog-primary-button" onClick={() => void openDialog('create')} type="button">
            <span aria-hidden="true">＋</span>
            {config.action.replace(/^\+\s*/, '')}
          </button>
        </div>

        <section className="catalog-filter-card" aria-label="Bộ lọc danh mục">
          <label className="catalog-search">
            <span className="search-icon" aria-hidden="true">⌕</span>
            <input
              aria-label="Tìm kiếm"
              onChange={(event) => {
                setQuery(event.target.value)
                resetPaging()
              }}
              placeholder={config.searchPlaceholder}
              value={query}
            />
          </label>

          {config.filters.map((filter) => (
            <select
              aria-label={filter.label}
              className="catalog-select"
              key={filter.key}
              onChange={(event) => changeFilter(filter.key, event.target.value)}
              value={filters[filter.key] ?? ''}
            >
              <option value="">{filter.label}</option>
              {optionsOf(filter).map((option) => (
                <option key={option.value} value={option.value}>{option.label}</option>
              ))}
            </select>
          ))}

          <div className="filter-actions">
            <button className="catalog-filter-button" onClick={reload} type="button">
              <span aria-hidden="true">⌕</span> Lọc
            </button>
            <button className="catalog-clear-button" onClick={clearFilters} type="button">
              Xóa lọc
            </button>
          </div>
        </section>

        <section
          aria-busy={loading}
          aria-label={`Danh sách ${config.title.toLocaleLowerCase('vi')}`}
          className="catalog-table-card"
        >
          <div className="catalog-tabs" role="tablist" aria-label="Lọc nhanh">
            {config.tabs.map((tab) => (
              <button
                aria-selected={activeTab === tab.value}
                className={`catalog-tab${activeTab === tab.value ? ' is-active' : ''}`}
                key={tab.value}
                onClick={() => selectTab(tab.value)}
                role="tab"
                type="button"
              >
                {tab.label}
              </button>
            ))}
          </div>

          {selectedIds.length > 0 && (
            <div className="selection-bar selection-actions" role="status">
              Đã chọn {selectedIds.length} bản ghi
              <button
                className="catalog-primary-button selection-export-button"
                onClick={exportSelectedRows}
                type="button"
              >
                Xuất đã chọn
              </button>
              <button className="text-action" onClick={() => setSelectedRows([])} type="button">
                Bỏ chọn
              </button>
            </div>
          )}

          {truncated && (
            <div className="selection-bar" role="status">
              Chỉ hiển thị 50 sản phẩm thiếu hàng đầu tiên.
            </div>
          )}

          <div className="catalog-table-scroll">
            <table className="catalog-table">
              <colgroup>
                <col className="checkbox-column" />
                {config.columns.map((column) => (
                  <col key={column.key} style={{ width: column.width }} />
                ))}
                <col className="actions-column" />
              </colgroup>
              <thead>
                <tr>
                  <th>
                    <input
                      aria-label="Chọn tất cả trên trang"
                      checked={rows.length > 0 && rows.every((row) => selectedIds.includes(row.id))}
                      onChange={toggleVisibleRows}
                      type="checkbox"
                    />
                  </th>
                  {config.columns.map((column) => <th key={column.key}>{column.label}</th>)}
                  <th>Thao tác</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>
                      <input
                        aria-label={`Chọn ${row.name}`}
                        checked={selectedIds.includes(row.id)}
                        onChange={() => toggleRow(row)}
                        type="checkbox"
                      />
                    </td>
                    {config.columns.map((column) => (
                      <td key={column.key} title={String(displayValue(column.key, row[column.key]))}>
                        {column.key === 'hasSerial' ? (
                          <span className={`serial-tag${row.hasSerial ? ' is-yes' : ''}`}>
                            {displayValue(column.key, row[column.key])}
                          </span>
                        ) : (
                          displayValue(column.key, row[column.key])
                        )}
                      </td>
                    ))}
                    <td>
                      <div className="row-actions">
                        <button className="text-action" onClick={() => void openDialog('view', row)} type="button">
                          Xem
                        </button>
                        <button className="text-action" onClick={() => void openDialog('edit', row)} type="button">
                          Sửa
                        </button>
                        <button className="text-action" onClick={() => void remove(row)} type="button">
                          Xóa
                        </button>
                      </div>
                    </td>
                  </tr>
                ))}
                {loadError && (
                  <tr>
                    <td className="empty-cell" colSpan={config.columns.length + 2}>
                      <strong>Không tải được dữ liệu</strong>
                      <span role="alert">{loadError}</span>
                      <button className="text-action" onClick={reload} type="button">Thử lại</button>
                    </td>
                  </tr>
                )}
                {!loadError && loading && rows.length === 0 && (
                  <tr>
                    <td className="empty-cell" colSpan={config.columns.length + 2}>
                      <span role="status">Đang tải…</span>
                    </td>
                  </tr>
                )}
                {!loadError && !loading && rows.length === 0 && (
                  <tr>
                    <td className="empty-cell" colSpan={config.columns.length + 2}>
                      <span className="empty-icon" aria-hidden="true">⌕</span>
                      <strong>Không tìm thấy dữ liệu</strong>
                      <span>Thử thay đổi từ khóa hoặc bộ lọc.</span>
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>

          <footer className="catalog-pagination">
            <span>
              {totalElements === 0
                ? 'Không có bản ghi'
                : `Hiển thị ${page * pageSize + 1}–${Math.min((page + 1) * pageSize, totalElements)} trong ${totalElements} bản ghi`}
            </span>
            <div className="pagination-controls" aria-label="Phân trang">
              <button
                aria-label="Trang trước"
                disabled={page === 0}
                onClick={() => setPage((current) => Math.max(0, current - 1))}
                type="button"
              >
                ‹
              </button>
              {pageWindow(page, pageCount).map((index) => (
                <button
                  aria-current={page === index ? 'page' : undefined}
                  className={page === index ? 'is-current' : ''}
                  key={index}
                  onClick={() => setPage(index)}
                  type="button"
                >
                  {index + 1}
                </button>
              ))}
              <button
                aria-label="Trang sau"
                disabled={page >= pageCount - 1}
                onClick={() => setPage((current) => Math.min(pageCount - 1, current + 1))}
                type="button"
              >
                ›
              </button>
            </div>
          </footer>
        </section>

        {toast && (
          <div className={`catalog-toast${toastIsError ? ' is-error' : ''}`} role={toastIsError ? 'alert' : 'status'}>
            <span aria-hidden="true">{toastIsError ? '!' : '✓'}</span>
            {toast}
            <button aria-label="Đóng thông báo" onClick={() => showToast('')} type="button">×</button>
          </div>
        )}

        {dialog && (
          <CatalogDialog
            config={config}
            feedback={dialogError}
            mode={dialog}
            onClose={closeDialog}
            onSave={submit}
            optionsOf={optionsOf}
            row={editingRow}
            saving={saving}
          />
        )}
      </div>
    </AppShell>
  )
}

/** Kiểm tra nhanh phía FE những luật mà backend cũng kiểm (backend vẫn là nguồn quyết định). */
function validate(kind: CatalogKind, values: Record<string, unknown>): string | undefined {
  if (kind === 'products') {
    if (values.code !== undefined && !/^[A-Za-z0-9_.-]+$/.test(String(values.code))) {
      return 'Mã sản phẩm chỉ gồm chữ, số, dấu chấm, gạch dưới và gạch nối.'
    }
    for (const key of ['minStock', 'warrantyMonths']) {
      const value = values[key]
      if (typeof value === 'number' && (!Number.isInteger(value) || value < 0)) {
        return 'Tồn tối thiểu và thời hạn bảo hành phải là số nguyên không âm.'
      }
    }
  }
  if (kind === 'suppliers' && !taxCodePattern.test(String(values.taxCode))) return 'Mã số thuế gồm 10 số hoặc 10 số-3 số.'
  if (kind === 'customers' && values.customerType === 'BUSINESS' && !taxCodePattern.test(String(values.taxCode ?? ''))) {
    return 'Khách hàng doanh nghiệp cần mã số thuế hợp lệ.'
  }
  return undefined
}

function CatalogDialog({
  config,
  feedback,
  mode,
  onClose,
  onSave,
  optionsOf,
  row,
  saving,
}: {
  config: CatalogConfig
  feedback: string
  mode: 'create' | 'edit' | 'view'
  onClose: () => void
  onSave: (event: FormEvent<HTMLFormElement>) => void
  optionsOf: (source: { options?: Option[]; optionsFrom?: 'groups' }) => Option[]
  row?: CatalogRow
  saving: boolean
}) {
  const readonly = mode === 'view'
  const title =
    mode === 'create'
      ? config.kind === 'groups' ? 'Thêm nhóm sản phẩm' : `Thêm ${config.title.toLocaleLowerCase('vi')}`
      : mode === 'edit'
        ? `Sửa ${config.title.toLocaleLowerCase('vi')}`
        : `Chi tiết ${config.title.toLocaleLowerCase('vi')}`

  return (
    <div
      className="dialog-backdrop"
      onMouseDown={(event) => {
        if (event.target === event.currentTarget) onClose()
      }}
      role="presentation"
    >
      <section aria-labelledby="catalog-dialog-title" aria-modal="true" className="catalog-dialog" role="dialog">
        <header className="dialog-header">
          <h2 id="catalog-dialog-title">{title}</h2>
          <button aria-label="Đóng" className="dialog-close" onClick={onClose} type="button">×</button>
        </header>

        <form className="dialog-form" onSubmit={onSave}>
          <div className="dialog-fields">
            {config.fields.map((field) => {
              const disabled = readonly || (field.createOnly === true && mode === 'edit')
              return (
                <label
                  className={`dialog-field${field.type === 'checkbox' ? ' checkbox-field' : ''}`}
                  key={field.key}
                >
                  {field.type === 'checkbox' ? (
                    <>
                      <input defaultChecked={Boolean(fieldValue(field, row))} disabled={disabled} name={field.key} type="checkbox" />
                      <span>{field.label}</span>
                    </>
                  ) : (
                    <>
                      <span>{field.label}{field.required && <b> *</b>}</span>
                      {field.type === 'select' ? (
                        <select
                          defaultValue={String(fieldValue(field, row))}
                          disabled={disabled}
                          name={field.key}
                          required={field.required}
                        >
                          <option value="">{field.placeholder}</option>
                          {optionsOf(field).map((option) => (
                            <option key={option.value} value={option.value}>{option.label}</option>
                          ))}
                        </select>
                      ) : (
                        <input
                          defaultValue={String(fieldValue(field, row))}
                          disabled={disabled}
                          name={field.key}
                          min={field.type === 'number' ? '0' : undefined}
                          placeholder={field.placeholder}
                          required={field.required && !disabled}
                          step={
                            field.type !== 'number'
                              ? undefined
                              : field.key === 'minStock' || field.key === 'warrantyMonths'
                                ? '1'
                                : '0.01'
                          }
                          type={field.type ?? 'text'}
                        />
                      )}
                    </>
                  )}
                </label>
              )
            })}
          </div>

          {feedback && <p className="dialog-feedback" role="alert">{feedback}</p>}

          <footer className="dialog-footer">
            <button className="catalog-clear-button" onClick={onClose} type="button">
              {readonly ? 'Đóng' : 'Hủy'}
            </button>
            {!readonly && (
              <button className="catalog-primary-button" disabled={saving} type="submit">
                {saving ? 'Đang lưu…' : mode === 'edit' ? 'Lưu thay đổi' : 'Thêm mới'}
              </button>
            )}
          </footer>
        </form>
      </section>
    </div>
  )
}

export default CatalogPage
