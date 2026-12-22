import type { Config } from './config.js'
import { normalize, unauthorized, unavailable } from './envelope.js'
import type { UpstreamResult } from './envelope.js'
import type { Session, SessionStore, Tokens } from './session.js'

export type CallOptions = {
  query?: Record<string, string | number | boolean | undefined>
  body?: unknown
  /** IP thật của client, gửi qua X-Forwarded-For để gateway giới hạn tốc độ và ghi lịch sử đăng nhập đúng người. */
  ip?: string
  /** Chỉ các header trong danh sách cho phép (xem forward.ts) mới tới được đây. */
  headers?: Record<string, string>
}

type TokenData = { accessToken: string; refreshToken: string; expiresIn: number }

/** Refresh sớm một chút trước khi access token hết hạn để tránh một vòng 401 không cần thiết. */
const REFRESH_SKEW_MS = 15_000

export class Gateway {
  constructor(
    private readonly config: Config,
    private readonly sessions: SessionStore,
    private readonly fetchFn: typeof fetch = fetch,
  ) {}

  /** Gọi API công khai (login, quên mật khẩu...): gắn tenant mặc định, không có token. */
  publicCall(method: string, path: string, opts: CallOptions = {}): Promise<UpstreamResult> {
    return this.send(method, path, opts, { 'X-Tenant-Id': this.config.defaultTenant })
  }

  /** Gọi API cần đăng nhập bằng token của phiên; tự refresh khi gần hết hạn hoặc gặp 401. */
  async call(session: Session, method: string, path: string, opts: CallOptions = {}): Promise<UpstreamResult> {
    if (!(await this.ensureFresh(session))) return unauthorized()
    const usedToken = session.accessToken
    const first = await this.send(method, path, opts, { Authorization: `Bearer ${usedToken}` })
    if (first.status !== 401) return first

    if (!(await this.refresh(session, usedToken))) return unauthorized()
    const retry = await this.send(method, path, opts, { Authorization: `Bearer ${session.accessToken}` })
    if (retry.status === 401) {
      this.sessions.delete(session.id)
      return unauthorized()
    }
    return retry
  }

  /** Refresh nếu access token sắp hết hạn. Trả false khi cần refresh nhưng không được. */
  async ensureFresh(session: Session): Promise<boolean> {
    if (session.accessExpiresAt - REFRESH_SKEW_MS > Date.now()) return true
    return this.refresh(session, session.accessToken)
  }

  /**
   * Refresh token bị xoay vòng ở backend (dùng một lần). Nhiều request cùng gặp 401 phải dùng chung MỘT lần refresh,
   * nếu không request thứ hai gửi token cũ đã chết và người dùng bị đăng xuất oan.
   * `staleToken` là access token mà request đã dùng: nếu phiên đã có token mới hơn thì không cần refresh nữa.
   * Trả false khi không refresh được: backend từ chối (4xx) thì xóa phiên; lỗi tạm thời (5xx/mạng) thì giữ phiên.
   */
  refresh(session: Session, staleToken: string): Promise<boolean> {
    if (session.accessToken !== staleToken) return Promise.resolve(true)
    session.refreshing ??= this.doRefresh(session).finally(() => {
      session.refreshing = undefined
    })
    return session.refreshing
  }

  private async doRefresh(session: Session): Promise<boolean> {
    const result = await this.publicCall('POST', '/api/v1/auth/refresh', { body: { refreshToken: session.refreshToken } })
    const tokens = readTokens(result)
    if (tokens) {
      this.sessions.setTokens(session, tokens)
      return true
    }
    if (result.status >= 400 && result.status < 500) this.sessions.delete(session.id)
    return false
  }

  private async send(
    method: string,
    path: string,
    opts: CallOptions,
    auth: Record<string, string>,
  ): Promise<UpstreamResult> {
    const url = new URL(this.config.gatewayUrl + path)
    for (const [key, value] of Object.entries(opts.query ?? {})) {
      if (value !== undefined && value !== '') url.searchParams.set(key, String(value))
    }
    const headers: Record<string, string> = { Accept: 'application/json', ...opts.headers, ...auth }
    if (opts.ip) headers['X-Forwarded-For'] = opts.ip
    if (opts.body !== undefined) headers['Content-Type'] = 'application/json'

    try {
      const response = await this.fetchFn(url, {
        method,
        headers,
        body: opts.body === undefined ? undefined : JSON.stringify(opts.body),
        signal: AbortSignal.timeout(this.config.upstreamTimeoutMs),
      })
      return normalize(response.status, await response.text(), response.headers.get('retry-after') ?? undefined)
    } catch {
      return unavailable()
    }
  }
}

/** Đọc TokenResponse từ kết quả login/refresh; trả undefined nếu không thành công hoặc dữ liệu sai dạng. */
export function readTokens(result: UpstreamResult): Tokens | undefined {
  if (result.status !== 200 || !result.body.success) return undefined
  const data = result.body.data as Partial<TokenData> | undefined
  if (!data || typeof data.accessToken !== 'string' || typeof data.refreshToken !== 'string') return undefined
  return { accessToken: data.accessToken, refreshToken: data.refreshToken, expiresInSeconds: Number(data.expiresIn) || 60 }
}
