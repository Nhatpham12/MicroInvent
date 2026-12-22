import axios from 'axios'
import type { AxiosRequestConfig } from 'axios'

/** Lỗi từ BFF theo khuôn { success:false, error:{ code, message, details } } của backend. */
export class ApiError extends Error {
  readonly status: number
  readonly code: string
  /** Với VALIDATION_ERROR: map tên trường → thông báo. */
  readonly details?: Record<string, string>

  constructor(status: number, code: string, message: string, details?: Record<string, string>) {
    super(message)
    this.status = status
    this.code = code
    this.details = details
  }
}

type Envelope<T> = { success: boolean; data: T; meta?: Record<string, unknown>; error?: { code: string; message: string; details?: unknown } }

// Cookie phiên (HttpOnly) do BFF đặt; FE không bao giờ nhìn thấy token. Header tùy chỉnh bắt buộc cho request ghi (chống CSRF).
const client = axios.create({
  baseURL: '/api',
  withCredentials: true,
  timeout: 20_000,
  headers: { 'X-Requested-With': 'XMLHttpRequest' },
})

let onUnauthorized: () => void = () => {}
/** authStore đăng ký hàm này để biết khi phiên hết hạn (BFF trả 401). */
export function setUnauthorizedHandler(handler: () => void) {
  onUnauthorized = handler
}

export async function request<T>(config: AxiosRequestConfig, options: { silent401?: boolean } = {}) {
  try {
    const response = await client.request<Envelope<T>>(config)
    return { data: response.data.data, meta: response.data.meta }
  } catch (error) {
    if (!axios.isAxiosError(error)) throw error
    const status = error.response?.status ?? 0
    const body = error.response?.data as Envelope<unknown> | undefined
    if (status === 401 && !options.silent401) onUnauthorized()
    if (body?.error) {
      throw new ApiError(status, body.error.code, body.error.message, asFieldMap(body.error.details))
    }
    throw new ApiError(status, 'NETWORK_ERROR', 'Không kết nối được máy chủ. Vui lòng thử lại.')
  }
}

function asFieldMap(details: unknown): Record<string, string> | undefined {
  if (typeof details !== 'object' || details === null || Array.isArray(details)) return undefined
  const entries = Object.entries(details).filter(([, value]) => typeof value === 'string')
  return entries.length ? (Object.fromEntries(entries) as Record<string, string>) : undefined
}

/** Thông báo hiển thị cho người dùng: lỗi trường đầu tiên (nếu có) hoặc message chung. */
export function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    const first = error.details ? Object.entries(error.details)[0] : undefined
    return first ? `${error.message}: ${first[1]}` : error.message
  }
  return 'Đã xảy ra lỗi. Vui lòng thử lại.'
}
