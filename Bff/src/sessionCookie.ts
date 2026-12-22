import type { Config } from './config.js'

export const SESSION_COOKIE = 'mi_sid'

/** Cookie phiên: JS trong trình duyệt không đọc được (HttpOnly), không gửi kèm request từ site khác (Strict). */
export function cookieOptions(config: Config) {
  return { path: '/', httpOnly: true, sameSite: 'strict' as const, secure: config.cookieSecure }
}
