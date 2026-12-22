import { randomUUID } from 'node:crypto'
import { createServer } from 'node:http'
import type { IncomingHttpHeaders, Server } from 'node:http'
import type { AddressInfo } from 'node:net'
import { buildApp } from '../src/app.js'
import { loadConfig } from '../src/config.js'

export type Seen = { method: string; path: string; headers: IncomingHttpHeaders; body: string }
type Reply = { status?: number; body?: unknown; raw?: string; delayMs?: number }
export type Handler = (req: Seen) => Reply | Promise<Reply>

/** Gateway giả: ghi lại mọi request và trả lời bằng handler do test cung cấp. */
export async function startStub(handler: Handler) {
  const seen: Seen[] = []
  const server: Server = createServer((req, res) => {
    const chunks: Buffer[] = []
    req.on('data', (chunk: Buffer) => chunks.push(chunk))
    req.on('end', async () => {
      const entry: Seen = { method: req.method ?? '', path: req.url ?? '', headers: req.headers, body: Buffer.concat(chunks).toString() }
      seen.push(entry)
      const reply = await handler(entry)
      if (reply.delayMs) await new Promise((resolve) => setTimeout(resolve, reply.delayMs))
      res.statusCode = reply.status ?? 200
      res.setHeader('content-type', 'application/json')
      res.end(reply.raw ?? JSON.stringify(reply.body ?? { success: true }))
    })
  })
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve))
  const url = `http://127.0.0.1:${(server.address() as AddressInfo).port}`
  return { seen, url, close: () => new Promise<void>((resolve) => server.close(() => resolve())) }
}

export const ok = (data: unknown, meta?: unknown) => ({ status: 200, body: { success: true, data, ...(meta ? { meta } : {}) } })
export const err = (status: number, code: string, message = code) => ({ status, body: { success: false, error: { code, message } } })

export const user = { id: 1, username: 'admin', fullName: 'Quản trị', role: 'ADMIN', allWarehouses: true, warehouses: [], defaultWarehouseId: null }

/** TokenResponse giả; giá trị sinh ngẫu nhiên theo lần để test không phụ thuộc chuỗi cố định. */
export const tokens = (n: number, expiresIn = 900) => ({
  accessToken: `a${n}-${randomUUID()}`,
  refreshToken: `r${n}-${randomUUID()}`,
  tokenType: 'Bearer',
  expiresIn,
  user,
})

export function makeApp(gatewayUrl: string, env: Record<string, string> = {}) {
  return buildApp(loadConfig({ GATEWAY_URL: gatewayUrl, LOG_LEVEL: 'silent', ...env }))
}

export const CSRF = { 'x-requested-with': 'XMLHttpRequest' }

/** Đăng nhập qua BFF, trả header Cookie dùng cho các request sau. */
export async function login(app: ReturnType<typeof makeApp>): Promise<string> {
  const res = await app.inject({
    method: 'POST',
    url: '/api/auth/login',
    headers: CSRF,
    payload: { username: 'admin', password: randomUUID() },
  })
  const cookie = res.cookies.find((c) => c.name === 'mi_sid')
  if (!cookie) throw new Error(`login thất bại: ${res.body}`)
  return `mi_sid=${cookie.value}`
}
