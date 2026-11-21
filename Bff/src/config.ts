/** Cấu hình đọc từ biến môi trường; không có khóa bí mật nào ở BFF. */
export type Config = {
  port: number
  host: string
  gatewayUrl: string
  defaultTenant: string
  allowedOrigins: string[]
  cookieSecure: boolean
  trustProxy: string
  sessionIdleMs: number
  upstreamTimeoutMs: number
  logLevel: string
}

function int(value: string | undefined, fallback: number): number {
  const parsed = Number(value)
  return Number.isInteger(parsed) && parsed > 0 ? parsed : fallback
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): Config {
  return {
    port: int(env.PORT, 3000),
    host: env.HOST ?? '0.0.0.0',
    gatewayUrl: (env.GATEWAY_URL ?? 'http://localhost:8080').replace(/\/+$/, ''),
    defaultTenant: env.DEFAULT_TENANT ?? 'tigernet',
    allowedOrigins: (env.ALLOWED_ORIGINS ?? 'http://localhost:5173')
      .split(',')
      .map((origin) => origin.trim())
      .filter(Boolean),
    cookieSecure: env.COOKIE_SECURE === 'true',
    trustProxy: env.TRUST_PROXY ?? 'loopback,linklocal,uniquelocal',
    sessionIdleMs: int(env.SESSION_IDLE_SECONDS, 604_800) * 1000,
    upstreamTimeoutMs: int(env.UPSTREAM_TIMEOUT_MS, 10_000),
    logLevel: env.LOG_LEVEL ?? 'info',
  }
}
