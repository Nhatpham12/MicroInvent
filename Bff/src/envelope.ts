/** Khuôn JSON chung của backend: { success, data, meta, error }. */
export type ApiError = { code: string; message: string; details?: unknown }
export type Envelope<T = unknown> = { success: boolean; data?: T; meta?: unknown; error?: ApiError }
export type UpstreamResult<T = unknown> = { status: number; body: Envelope<T>; retryAfter?: string }

export function fail(status: number, code: string, message: string, details?: unknown): UpstreamResult {
  return { status, body: { success: false, error: { code, message, ...(details === undefined ? {} : { details }) } } }
}

export const unauthorized = () => fail(401, 'UNAUTHORIZED', 'Chưa đăng nhập hoặc phiên đã hết hạn')
export const unavailable = () => fail(503, 'SERVICE_UNAVAILABLE', 'Dịch vụ tạm thời không khả dụng')

/**
 * Chuẩn hóa phản hồi của gateway thành envelope. Phản hồi không phải envelope (HTML lỗi, rỗng, 429 của gateway...)
 * không được chuyển nguyên văn cho client: đổi sang mã lỗi chuẩn theo status.
 */
export function normalize(status: number, text: string, retryAfter?: string): UpstreamResult {
  let parsed: unknown
  try {
    parsed = text ? JSON.parse(text) : undefined
  } catch {
    parsed = undefined
  }
  if (isEnvelope(parsed)) return { status, body: parsed, retryAfter }
  if (status === 429) return { ...fail(429, 'TOO_MANY_REQUESTS', 'Gửi quá nhiều yêu cầu, vui lòng thử lại sau'), retryAfter }
  if (status === 502 || status === 503 || status === 504) return unavailable()
  if (status >= 200 && status < 300) return { status, body: { success: true } }
  if (status === 401) return unauthorized()
  return fail(status >= 400 && status < 500 ? status : 500, 'INTERNAL_ERROR', 'Lỗi hệ thống')
}

function isEnvelope(value: unknown): value is Envelope {
  return typeof value === 'object' && value !== null && typeof (value as Envelope).success === 'boolean'
}
