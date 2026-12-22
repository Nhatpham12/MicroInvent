import { Fragment, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { AppShell } from '../../components/AppShell'
import { fetchAuditLogs, useRealApi } from './adminApi'
import type { AuditFilter, AuditLog, Page } from './adminApi'
import './AdminPages.css'

const pageSize = 15

const actionLabels: Record<string, string> = {
  LOGIN: 'Đăng nhập',
  CREATE: 'Tạo',
  UPDATE: 'Sửa',
  DELETE: 'Xóa',
  CONFIRM: 'Xác nhận',
  EXPORT: 'Xuất',
  CANCEL: 'Hủy',
  BACKUP: 'Backup',
  LOGOUT: 'Đăng xuất',
  LOCK: 'Khóa tạm (sai mật khẩu)',
  UNLOCK: 'Mở khóa',
  DISABLE: 'Vô hiệu hóa',
  ENABLE: 'Kích hoạt',
  ASSIGN_WAREHOUSES: 'Gán kho',
  CHANGE_PASSWORD: 'Đổi mật khẩu',
  RESET_PASSWORD: 'Đặt lại mật khẩu (OTP)',
  ADMIN_RESET_PASSWORD: 'Admin đặt lại mật khẩu',
  PAYMENT_IN: 'Thu tiền',
  PAYMENT_OUT: 'Chi / hoàn tiền',
  CHANGE_STATUS: 'Đổi trạng thái',
  SET_DEFAULT: 'Đặt mặc định',
  EXTEND: 'Gia hạn',
  RELEASE: 'Nhả giữ hàng',
  MARK_DAMAGED: 'Đánh dấu hỏng',
  SUBMIT: 'Gửi duyệt',
  APPROVE: 'Duyệt',
  REJECT: 'Từ chối',
  SHIP: 'Xuất đi',
  RECEIVE: 'Nhận hàng',
  RESOLVE_DISCREPANCY: 'Xử lý sai lệch',
  COMPLETE: 'Hoàn tất',
  COUNT: 'Ghi số đếm',
  SPLIT: 'Tách phiếu',
  RETURN: 'Trả hàng',
  IMPORT: 'Nhập Excel',
  UPLOAD_IMAGE: 'Tải ảnh',
}

const entityLabels: Record<string, string> = {
  USER: 'Người dùng',
  PRODUCT: 'Sản phẩm',
  PRODUCT_GROUP: 'Nhóm sản phẩm',
  SUPPLIER: 'Nhà cung cấp',
  CUSTOMER: 'Khách hàng',
  WAREHOUSE: 'Kho',
  RECEIPT: 'Phiếu nhập',
  EXPORT_SLIP: 'Phiếu xuất',
  REPORT_EXPORT: 'File báo cáo',
  BACKUP: 'Bản backup',
  SYSTEM_SETTING: 'Cấu hình hệ thống',
  PAYMENT: 'Thanh toán',
  MIN_STOCK: 'Ngưỡng tồn tối thiểu',
  HOLD: 'Giữ hàng',
  DAMAGED: 'Hàng hỏng',
  TRANSFER: 'Phiếu chuyển kho',
  STOCKTAKE: 'Phiếu kiểm kê',
  SALES_RETURN: 'Phiếu đổi trả',
  RENTAL: 'Phiếu thuê / mượn',
}

function formatTime(value: string) {
  const d = new Date(value)
  return Number.isNaN(d.getTime()) ? value : d.toLocaleString('vi-VN')
}

function JsonBlock({ title, value }: { title: string; value: unknown }) {
  return (
    <div className="admin-json">
      <span>{title}</span>
      <pre>{value == null ? '—' : JSON.stringify(value, null, 2)}</pre>
    </div>
  )
}

const emptyFilter: AuditFilter = { page: 0, size: pageSize }

function AuditLogPage() {
  const [draft, setDraft] = useState<AuditFilter>(emptyFilter)
  const [filter, setFilter] = useState<AuditFilter>(emptyFilter)
  // Kết quả gắn với bộ lọc đã gọi; bộ lọc đổi mà chưa có kết quả mới = đang tải
  const [result, setResult] = useState<{ filter: AuditFilter; data?: Page<AuditLog>; error?: string } | null>(null)
  const [formError, setFormError] = useState('')
  const [openId, setOpenId] = useState<number | null>(null)

  useEffect(() => {
    let cancelled = false
    fetchAuditLogs(filter)
      .then((data) => !cancelled && setResult({ filter, data }))
      .catch((e: Error) => !cancelled && setResult((prev) => ({ filter, data: prev?.data, error: e.message })))
    return () => {
      cancelled = true
    }
  }, [filter])

  const loading = result?.filter !== filter
  const data = result?.data ?? null
  const error = formError || (loading ? '' : (result?.error ?? ''))

  function submit(event: FormEvent) {
    event.preventDefault()
    if (draft.from && draft.to && draft.from > draft.to) {
      setFormError('Ngày bắt đầu phải trước ngày kết thúc')
      return
    }
    setFormError('')
    setFilter({ ...draft, page: 0, size: pageSize })
  }

  function reset() {
    setFormError('')
    setDraft(emptyFilter)
    setFilter(emptyFilter)
  }

  const set = (key: keyof AuditFilter) => (e: { target: { value: string } }) =>
    setDraft((d) => ({ ...d, [key]: e.target.value }))

  const page = data?.page ?? 0
  const totalPages = data?.totalPages ?? 1

  return (
    <AppShell activePath="/admin/audit-logs">
      <section className="admin-page">
        <div className="admin-title-row">
          <div>
            <p className="admin-breadcrumb">Quản trị / Nhật ký thao tác</p>
            <h1>Nhật ký thao tác</h1>
          </div>
          {!useRealApi && <span className="admin-badge">Dữ liệu mẫu</span>}
        </div>

        <form className="admin-filters" onSubmit={submit}>
          <label>
            Từ ngày
            <input type="date" value={draft.from ?? ''} onChange={set('from')} />
          </label>
          <label>
            Đến ngày
            <input type="date" value={draft.to ?? ''} onChange={set('to')} />
          </label>
          <label>
            Người thao tác
            <input placeholder="Tên đăng nhập" value={draft.username ?? ''} onChange={set('username')} />
          </label>
          <label>
            Hành động
            <select value={draft.action ?? ''} onChange={set('action')}>
              <option value="">Tất cả</option>
              {Object.entries(actionLabels).map(([code, label]) => (
                <option key={code} value={code}>
                  {label}
                </option>
              ))}
            </select>
          </label>
          <label>
            Đối tượng
            <select value={draft.entity ?? ''} onChange={set('entity')}>
              <option value="">Tất cả</option>
              {Object.entries(entityLabels).map(([code, label]) => (
                <option key={code} value={code}>
                  {label}
                </option>
              ))}
            </select>
          </label>
          <div className="admin-filter-actions">
            <button className="admin-button is-primary" type="submit">
              Lọc
            </button>
            <button className="admin-button" type="button" onClick={reset}>
              Xóa lọc
            </button>
          </div>
        </form>

        {error && (
          <div className="admin-alert" role="alert">
            {error}
          </div>
        )}

        <div className="admin-table-wrap" aria-busy={loading}>
          <table className="admin-table">
            <thead>
              <tr>
                <th>Thời gian</th>
                <th>Người thao tác</th>
                <th>Kho</th>
                <th>Hành động</th>
                <th>Đối tượng</th>
                <th>Mã</th>
                <th>Service</th>
                <th>IP</th>
                <th aria-label="Chi tiết" />
              </tr>
            </thead>
            <tbody>
              {data?.content.length === 0 && (
                <tr>
                  <td className="admin-empty" colSpan={9}>
                    Không có dòng nhật ký nào khớp bộ lọc
                  </td>
                </tr>
              )}
              {data?.content.map((row) => (
                <Fragment key={row.id}>
                  <tr className={openId === row.id ? 'is-open' : undefined}>
                    <td>{formatTime(row.createdAt)}</td>
                    <td>{row.username ?? '—'}</td>
                    <td>{row.warehouseCode ? `${row.warehouseCode} · ${row.warehouseName ?? ''}` : '—'}</td>
                    <td>
                      <span className={`admin-tag is-${row.action.toLowerCase()}`}>
                        {actionLabels[row.action] ?? row.action}
                      </span>
                    </td>
                    <td>{entityLabels[row.entity] ?? row.entity}</td>
                    <td>{row.entityId ?? '—'}</td>
                    <td className="admin-muted">{row.service}</td>
                    <td className="admin-muted">{row.ipAddress ?? '—'}</td>
                    <td>
                      <button
                        className="admin-link"
                        type="button"
                        onClick={() => setOpenId(openId === row.id ? null : row.id)}
                        aria-expanded={openId === row.id}
                      >
                        {openId === row.id ? 'Ẩn' : 'Xem'}
                      </button>
                    </td>
                  </tr>
                  {openId === row.id && (
                    <tr className="admin-detail-row">
                      <td colSpan={9}>
                        <JsonBlock title="Trước" value={row.before} />
                        <JsonBlock title="Sau" value={row.after} />
                      </td>
                    </tr>
                  )}
                </Fragment>
              ))}
            </tbody>
          </table>
        </div>

        <div className="admin-pager">
          <span>{data ? `${data.totalElements.toLocaleString('vi-VN')} dòng` : loading ? 'Đang tải…' : ''}</span>
          <button
            className="admin-button"
            type="button"
            disabled={page <= 0 || loading}
            onClick={() => setFilter((f) => ({ ...f, page: f.page - 1 }))}
          >
            ‹ Trước
          </button>
          <span>
            Trang {page + 1}/{totalPages}
          </span>
          <button
            className="admin-button"
            type="button"
            disabled={page + 1 >= totalPages || loading}
            onClick={() => setFilter((f) => ({ ...f, page: f.page + 1 }))}
          >
            Sau ›
          </button>
        </div>
      </section>
    </AppShell>
  )
}

export default AuditLogPage
