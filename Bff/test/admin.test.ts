import { afterEach, describe, expect, it } from 'vitest'
import { CSRF, err, login, makeApp, ok, startStub, tokens } from './helpers.js'
import type { Handler, Seen } from './helpers.js'

const cleanups: Array<() => Promise<unknown>> = []
afterEach(async () => {
  while (cleanups.length) await cleanups.pop()!()
})

async function setup(routes: Record<string, Handler | { status: number; body: unknown }>) {
  const stub = await startStub((req: Seen) => {
    if (req.path === '/api/v1/auth/login') return ok(tokens(1))
    const route = routes[`${req.method} ${req.path.split('?')[0]!}`]
    if (!route) return err(404, 'NOT_FOUND')
    return typeof route === 'function' ? route(req) : route
  })
  const app = makeApp(stub.url)
  cleanups.push(() => app.close(), stub.close)
  const cookie = await login(app)
  return { stub, app, cookie }
}

const page = (content: unknown[]) => ok({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1 })

describe('nhật ký thao tác / backup', () => {
  it('nhật ký: chuyển bộ lọc sang report-service kèm token phiên', async () => {
    const { stub, app, cookie } = await setup({ 'GET /api/v1/audit-logs': page([{ id: 7, action: 'CREATE' }]) })
    const res = await app.inject({
      method: 'GET',
      url: '/api/audit-logs?from=2026-12-01&to=2026-12-22&username=ad&action=CREATE&entity=RECEIPT&page=1&size=20&sort=desc&evil=1',
      headers: { cookie },
    })
    expect(res.statusCode).toBe(200)
    expect(res.json().data.content[0].id).toBe(7)
    const seen = stub.seen.find((s) => s.path.startsWith('/api/v1/audit-logs'))!
    for (const part of ['from=2026-12-01', 'to=2026-12-22', 'username=ad', 'action=CREATE', 'entity=RECEIPT', 'page=1', 'sort=desc']) {
      expect(seen.path).toContain(part)
    }
    expect(seen.path).not.toContain('evil')
    expect(seen.headers.authorization).toMatch(/^Bearer a1-/)
  })

  it('nhật ký: ngày sai định dạng bị chặn ở BFF', async () => {
    const { app, cookie } = await setup({})
    const res = await app.inject({ method: 'GET', url: '/api/audit-logs?from=22/12/2026', headers: { cookie } })
    expect(res.statusCode).toBe(400)
  })

  it('chưa đăng nhập thì 401, không gọi backend', async () => {
    const { stub, app } = await setup({})
    const res = await app.inject({ method: 'GET', url: '/api/admin/backups' })
    expect(res.statusCode).toBe(401)
    expect(stub.seen.some((s) => s.path.startsWith('/api/v1/admin/backups'))).toBe(false)
  })

  it('backup: lịch sử lọc theo trạng thái, 403 của backend chuyển nguyên', async () => {
    const { stub, app, cookie } = await setup({ 'GET /api/v1/admin/backups': err(403, 'FORBIDDEN', 'Không có quyền') })
    const res = await app.inject({ method: 'GET', url: '/api/admin/backups?status=SUCCESS', headers: { cookie } })
    expect(res.statusCode).toBe(403)
    expect(res.json().error.code).toBe('FORBIDDEN')
    expect(stub.seen.find((s) => s.path.startsWith('/api/v1/admin/backups'))!.path).toContain('status=SUCCESS')
  })

  it('backup ngay: cần header chống CSRF, 409 khi đang có bản khác chạy', async () => {
    const { app, cookie } = await setup({ 'POST /api/v1/admin/backups': err(409, 'CONFLICT', 'Đang có bản backup khác chạy') })
    const noCsrf = await app.inject({ method: 'POST', url: '/api/admin/backups', headers: { cookie } })
    expect(noCsrf.statusCode).toBe(403)
    const res = await app.inject({ method: 'POST', url: '/api/admin/backups', headers: { cookie, ...CSRF } })
    expect(res.statusCode).toBe(409)
  })
})
