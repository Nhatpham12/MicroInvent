import { useCallback, useEffect, useRef, useState } from 'react'
import { AppShell } from '../../components/AppShell'
import { ApiError, fetchBackups, startBackup, useRealApi } from './adminApi'
import type { BackupLog, BackupStatus, BackupTrigger, Page } from './adminApi'
import './AdminPages.css'

const pageSize = 10

const statusLabels: Record<BackupStatus, string> = {
  RUNNING: 'Đang chạy',
  SUCCESS: 'Thành công',
  FAILED: 'Thất bại',
}

function formatTime(value: string | null) {
  if (!value) return '—'
  const d = new Date(value)
  return Number.isNaN(d.getTime()) ? value : d.toLocaleString('vi-VN')
}

function formatSize(bytes: number | null) {
  if (bytes == null) return '—'
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

function BackupPage() {
  const [status, setStatus] = useState<BackupStatus | ''>('')
  const [trigger, setTrigger] = useState<BackupTrigger | ''>('')
  const [page, setPage] = useState(0)
  const [data, setData] = useState<Page<BackupLog> | null>(null)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [starting, setStarting] = useState(false)

  // Có bản backup đang chạy (bất kể bộ lọc / trang đang xem) – dùng để khóa nút và tự hỏi lại
  const [running, setRunning] = useState(false)
  // Chỉ nhận kết quả của lần tải mới nhất: lần hỏi lại cũ về sau không ghi đè bộ lọc vừa đổi
  const requestSeq = useRef(0)

  const load = useCallback(() => {
    const seq = ++requestSeq.current
    return Promise.all([
      fetchBackups({ status: status || undefined, triggerType: trigger || undefined, page, size: pageSize }),
      fetchBackups({ status: 'RUNNING', page: 0, size: 1 }),
    ])
      .then(([res, runningRes]) => {
        if (seq !== requestSeq.current) return
        setData(res)
        setRunning(runningRes.totalElements > 0)
        setError('')
      })
      .catch((e: Error) => {
        if (seq === requestSeq.current) setError(e.message)
      })
  }, [status, trigger, page])

  useEffect(() => {
    load()
  }, [load])

  // Có bản đang chạy thì hỏi lại mỗi 2 giây tới khi xong (API #71 không đẩy realtime)
  useEffect(() => {
    if (!running) return
    const timer = setInterval(load, 2000)
    return () => clearInterval(timer)
  }, [running, load])

  async function backupNow() {
    setStarting(true)
    setNotice('')
    setError('')
    try {
      await startBackup()
      setNotice('Đã bắt đầu backup. Kết quả sẽ cập nhật trong bảng bên dưới.')
      setPage(0)
      await load()
    } catch (e) {
      setError(e instanceof ApiError && e.status === 409 ? 'Đang có bản backup khác chạy, thử lại sau.' : String((e as Error).message))
    } finally {
      setStarting(false)
    }
  }

  const totalPages = data?.totalPages ?? 1

  return (
    <AppShell activePath="/admin/backups">
      <section className="admin-page">
        <div className="admin-title-row">
          <div>
            <p className="admin-breadcrumb">Quản trị / Sao lưu dữ liệu</p>
            <h1>Sao lưu dữ liệu</h1>
          </div>
          <div className="admin-title-actions">
            {!useRealApi && <span className="admin-badge">Dữ liệu mẫu</span>}
            <button className="admin-button is-primary" type="button" disabled={starting || running} onClick={backupNow}>
              {running ? 'Đang backup…' : starting ? 'Đang gửi…' : 'Backup ngay'}
            </button>
          </div>
        </div>

        <p className="admin-hint">
          Hệ thống tự backup lúc 02:00 hằng ngày (mysqldump toàn bộ database của tenant, nén .sql.gz) và giữ 14 ngày.
          File cũ hơn bị xóa tự động nên cột “File” hiện “Đã xóa”.
        </p>

        <div className="admin-filters is-compact">
          <label>
            Trạng thái
            <select
              value={status}
              onChange={(e) => {
                setStatus(e.target.value as BackupStatus | '')
                setPage(0)
              }}
            >
              <option value="">Tất cả</option>
              {Object.entries(statusLabels).map(([code, label]) => (
                <option key={code} value={code}>
                  {label}
                </option>
              ))}
            </select>
          </label>
          <label>
            Kiểu
            <select
              value={trigger}
              onChange={(e) => {
                setTrigger(e.target.value as BackupTrigger | '')
                setPage(0)
              }}
            >
              <option value="">Tất cả</option>
              <option value="AUTO">Tự động</option>
              <option value="MANUAL">Thủ công</option>
            </select>
          </label>
        </div>

        {notice && <div className="admin-alert is-info">{notice}</div>}
        {error && (
          <div className="admin-alert" role="alert">
            {error}
          </div>
        )}

        <div className="admin-table-wrap">
          <table className="admin-table">
            <thead>
              <tr>
                <th>Bắt đầu</th>
                <th>Kiểu</th>
                <th>Trạng thái</th>
                <th>File</th>
                <th>Dung lượng</th>
                <th>Thời gian chạy</th>
                <th>Số DB</th>
                <th>Lỗi</th>
              </tr>
            </thead>
            <tbody>
              {data?.content.length === 0 && (
                <tr>
                  <td className="admin-empty" colSpan={8}>
                    Chưa có bản backup nào
                  </td>
                </tr>
              )}
              {data?.content.map((b) => (
                <tr key={b.id}>
                  <td>{formatTime(b.startedAt)}</td>
                  <td>{b.triggerType === 'AUTO' ? 'Tự động' : 'Thủ công'}</td>
                  <td>
                    <span className={`admin-tag is-${b.status.toLowerCase()}`}>{statusLabels[b.status]}</span>
                  </td>
                  <td className="admin-mono">
                    {b.fileName ? (b.fileExists ? b.fileName : <span className="admin-muted">{b.fileName} (đã xóa)</span>) : '—'}
                  </td>
                  <td>{formatSize(b.sizeBytes)}</td>
                  <td>{b.durationSeconds == null ? '—' : `${b.durationSeconds} giây`}</td>
                  <td title={b.databases?.join(', ')}>{b.databases?.length ? b.databases.length : '—'}</td>
                  <td className="admin-error-cell">{b.error ?? ''}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>

        <div className="admin-pager">
          <span>{data ? `${data.totalElements} bản` : 'Đang tải…'}</span>
          <button className="admin-button" type="button" disabled={page <= 0} onClick={() => setPage(page - 1)}>
            ‹ Trước
          </button>
          <span>
            Trang {page + 1}/{totalPages}
          </span>
          <button
            className="admin-button"
            type="button"
            disabled={page + 1 >= totalPages}
            onClick={() => setPage(page + 1)}
          >
            Sau ›
          </button>
        </div>
      </section>
    </AppShell>
  )
}

export default BackupPage
