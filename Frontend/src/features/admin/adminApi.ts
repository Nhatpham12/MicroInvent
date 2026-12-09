// API màn admin phụ (T49): nhật ký thao tác (#73) + backup (#71–72) – hợp đồng ở Docs/api/export-backup-audit.md.
// Mặc định dùng dữ liệu mẫu (như các màn khác). Chạy với VITE_API_MODE=api để gọi backend thật qua `/api/v1`
// (vite dev proxy hoặc Caddy khi deploy); token đọc từ localStorage "microinvent.accessToken" cho tới khi có màn
// đăng nhập thật.
import { mockAuditLogs, mockBackups } from './adminMock'

export type AuditLog = {
  id: number
  userId: number | null
  username: string | null
  warehouseId: number | null
  warehouseCode: string | null
  warehouseName: string | null
  service: string
  action: string
  entity: string
  entityId: string | null
  before: unknown
  after: unknown
  ipAddress: string | null
  createdAt: string
}

export type AuditFilter = {
  from?: string
  to?: string
  username?: string
  action?: string
  entity?: string
  service?: string
  page: number
  size: number
}

export type BackupStatus = 'RUNNING' | 'SUCCESS' | 'FAILED'
export type BackupTrigger = 'AUTO' | 'MANUAL'

export type BackupLog = {
  id: number
  triggerType: BackupTrigger
  status: BackupStatus
  fileName: string | null
  fileExists: boolean
  databases: string[] | null
  sizeBytes: number | null
  durationSeconds: number | null
  error: string | null
  startedAt: string
  finishedAt: string | null
  triggeredBy: number | null
}

export type Page<T> = {
  content: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

export class ApiError extends Error {
  status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

export const useRealApi = import.meta.env.VITE_API_MODE === 'api'
const base = import.meta.env.VITE_API_BASE_URL ?? '/api/v1'

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const token = localStorage.getItem('microinvent.accessToken')
  const res = await fetch(base + path, {
    ...init,
    headers: {
      Accept: 'application/json',
      ...(init?.body ? { 'Content-Type': 'application/json' } : {}),
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
  })
  const body = await res.json().catch(() => null)
  if (!res.ok || body?.success === false) {
    const fallback: Record<number, string> = {
      401: 'Phiên đăng nhập hết hạn, vui lòng đăng nhập lại',
      403: 'Bạn không có quyền thực hiện thao tác này',
    }
    throw new ApiError(res.status, body?.error?.message ?? fallback[res.status] ?? `Lỗi ${res.status}`)
  }
  return body?.data as T
}

function query(params: Record<string, string | number | undefined>) {
  const q = new URLSearchParams()
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== '') q.set(k, String(v))
  })
  return q.toString()
}

const delay = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

function paginate<T>(rows: T[], page: number, size: number): Page<T> {
  return {
    content: rows.slice(page * size, page * size + size),
    page,
    size,
    totalElements: rows.length,
    totalPages: Math.max(1, Math.ceil(rows.length / size)),
  }
}

export async function fetchAuditLogs(f: AuditFilter): Promise<Page<AuditLog>> {
  if (useRealApi) {
    return request(`/audit-logs?${query({ ...f, sort: 'desc' })}`)
  }
  await delay(150)
  const rows = mockAuditLogs.filter((r) => {
    const day = r.createdAt.slice(0, 10)
    return (
      (!f.from || day >= f.from) &&
      (!f.to || day <= f.to) &&
      (!f.username || (r.username ?? '').toLowerCase().startsWith(f.username.toLowerCase())) &&
      (!f.action || r.action.toLowerCase() === f.action.toLowerCase()) &&
      (!f.entity || r.entity.toLowerCase() === f.entity.toLowerCase()) &&
      (!f.service || r.service === f.service)
    )
  })
  return paginate(rows, f.page, f.size)
}

export async function fetchBackups(params: {
  status?: BackupStatus
  triggerType?: BackupTrigger
  page: number
  size: number
}): Promise<Page<BackupLog>> {
  if (useRealApi) {
    return request(`/admin/backups?${query(params)}`)
  }
  await delay(150)
  const rows = mockBackups.filter(
    (b) => (!params.status || b.status === params.status) && (!params.triggerType || b.triggerType === params.triggerType),
  )
  return paginate(rows, params.page, params.size)
}

/** 202 + bản ghi RUNNING; đang có bản khác chạy → ApiError 409. */
export async function startBackup(): Promise<BackupLog> {
  if (useRealApi) {
    return request('/admin/backups', { method: 'POST' })
  }
  await delay(200)
  if (mockBackups.some((b) => b.status === 'RUNNING')) {
    throw new ApiError(409, 'Đang có bản backup khác chạy, thử lại sau')
  }
  const now = new Date()
  const id = Math.max(...mockBackups.map((b) => b.id)) + 1
  const running: BackupLog = {
    id,
    triggerType: 'MANUAL',
    status: 'RUNNING',
    fileName: null,
    fileExists: false,
    databases: null,
    sizeBytes: null,
    durationSeconds: null,
    error: null,
    startedAt: now.toISOString(),
    finishedAt: null,
    triggeredBy: 1,
  }
  mockBackups.unshift(running)
  // Giả lập job chạy nền ~3 giây rồi xong
  setTimeout(() => {
    Object.assign(running, {
      status: 'SUCCESS',
      fileName: `backup_tigernet_${now.toISOString().slice(0, 19).replace(/[-:T]/g, '')}.sql.gz`,
      fileExists: true,
      databases: mockBackups[1]?.databases ?? null,
      sizeBytes: 4_812_345,
      durationSeconds: 3,
      finishedAt: new Date().toISOString(),
    })
  }, 3000)
  return { ...running }
}
