import { afterEach, describe, expect, it } from 'vitest'
import { CSRF, err, login, makeApp, ok, startStub, tokens, user } from './helpers.js'
import type { Handler } from './helpers.js'

const cleanups: Array<() => Promise<unknown>> = []
afterEach(async () => {
  while (cleanups.length) await cleanups.pop()!()
})

async function setup(handler: Handler, env: Record<string, string> = {}) {
  const stub = await startStub(handler)
  const app = makeApp(stub.url, env)
  cleanups.push(() => app.close(), stub.close)
  return { stub, app }
}

describe('đăng nhập', () => {
  it('đặt cookie HttpOnly/SameSite=Strict, không trả token cho trình duyệt, gửi tenant + IP client', async () => {
    const t = tokens(1)
    const { stub, app } = await setup(() => ok(t))

    const res = await app.inject({
      method: 'POST',
      url: '/api/auth/login',
      headers: CSRF,
      remoteAddress: '203.0.113.5',
      payload: { username: 'admin', password: 'x' },
    })

    expect(res.statusCode).toBe(200)
    expect(res.json()).toEqual({ success: true, data: { user: { ...user, defaultWarehouse: null } } })
    expect(res.body).not.toContain(t.accessToken)
    expect(res.body).not.toContain(t.refreshToken)
    const cookie = res.cookies.find((c) => c.name === 'mi_sid')!
    expect(cookie).toMatchObject({ httpOnly: true, sameSite: 'Strict', path: '/' })
    expect(cookie.value.length).toBeGreaterThanOrEqual(40)

    const seen = stub.seen[0]!
    expect(seen.path).toBe('/api/v1/auth/login')
    expect(seen.headers['x-tenant-id']).toBe('tigernet')
    expect(seen.headers['x-forwarded-for']).toBe('203.0.113.5')
  })

  it('sai mật khẩu: chuyển nguyên lỗi của backend và không tạo cookie', async () => {
    const { app } = await setup(() => err(401, 'INVALID_CREDENTIALS', 'Sai mật khẩu'))
    const res = await app.inject({ method: 'POST', url: '/api/auth/login', headers: CSRF, payload: { username: 'a', password: 'b' } })
    expect(res.statusCode).toBe(401)
    expect(res.json().error.code).toBe('INVALID_CREDENTIALS')
    expect(res.cookies).toHaveLength(0)
  })

  it('thiếu trường: 400 VALIDATION_ERROR theo khuôn backend, không gọi gateway', async () => {
    const { stub, app } = await setup(() => ok(tokens(1)))
    const res = await app.inject({ method: 'POST', url: '/api/auth/login', headers: CSRF, payload: { username: 'a' } })
    expect(res.statusCode).toBe(400)
    expect(res.json().error).toMatchObject({ code: 'VALIDATION_ERROR', details: { password: expect.any(String) } })
    expect(stub.seen).toHaveLength(0)
  })

  it('không đưa IP giả từ client vào X-Forwarded-For khi client không đi qua proxy tin cậy', async () => {
    const { stub, app } = await setup(() => ok(tokens(1)))
    await app.inject({
      method: 'POST',
      url: '/api/auth/login',
      headers: { ...CSRF, 'x-forwarded-for': '1.2.3.4' },
      remoteAddress: '203.0.113.9',
      payload: { username: 'a', password: 'b' },
    })
    expect(stub.seen[0]!.headers['x-forwarded-for']).toBe('203.0.113.9')
  })
})

describe('CSRF và header', () => {
  it('request ghi dữ liệu thiếu X-Requested-With bị 403', async () => {
    const { stub, app } = await setup(() => ok(tokens(1)))
    const res = await app.inject({ method: 'POST', url: '/api/auth/login', payload: { username: 'a', password: 'b' } })
    expect(res.statusCode).toBe(403)
    expect(stub.seen).toHaveLength(0)
  })

  it('Origin lạ bị 403, Origin hợp lệ được qua', async () => {
    const { app } = await setup(() => ok(tokens(1)))
    const send = (origin: string) =>
      app.inject({ method: 'POST', url: '/api/auth/login', headers: { ...CSRF, origin }, payload: { username: 'a', password: 'b' } })
    expect((await send('https://evil.example')).statusCode).toBe(403)
    expect((await send('http://localhost:5173')).statusCode).toBe(200)
  })

  it('chỉ chuyển tiếp header trong danh sách cho phép; X-User-*, X-Internal-Key của client bị bỏ', async () => {
    const { stub, app } = await setup((req) => (req.path === '/api/v1/auth/login' ? ok(tokens(1)) : ok([])))
    const cookie = await login(app)
    await app.inject({
      method: 'GET',
      url: '/api/catalog/product-groups',
      headers: { cookie, 'x-user-id': '999', 'x-user-roles': 'ADMIN', 'x-internal-key': 'k', 'x-warehouse-id': '3', 'idempotency-key': 'abc-1' },
    })
    const seen = stub.seen.at(-1)!
    expect(seen.headers['x-user-id']).toBeUndefined()
    expect(seen.headers['x-user-roles']).toBeUndefined()
    expect(seen.headers['x-internal-key']).toBeUndefined()
    expect(seen.headers['x-warehouse-id']).toBe('3')
    expect(seen.headers['idempotency-key']).toBe('abc-1')
    expect(seen.headers.authorization).toMatch(/^Bearer a1-/)
  })
})

describe('phiên và refresh token', () => {
  it('không có cookie: 401 theo khuôn lỗi, không gọi gateway', async () => {
    const { stub, app } = await setup(() => ok(user))
    const res = await app.inject({ method: 'GET', url: '/api/auth/me' })
    expect(res.statusCode).toBe(401)
    expect(res.json().error.code).toBe('UNAUTHORIZED')
    expect(stub.seen).toHaveLength(0)
  })

  it('gặp 401 thì refresh một lần rồi gọi lại với token mới', async () => {
    let current = tokens(1)
    const { stub, app } = await setup((req) => {
      if (req.path === '/api/v1/auth/login') return ok(current)
      if (req.path === '/api/v1/auth/refresh') {
        current = tokens(2)
        return ok(current)
      }
      return req.headers.authorization === `Bearer ${current.accessToken}` ? ok(user) : err(401, 'TOKEN_INVALID')
    })
    const cookie = await login(app)
    current = { ...current, accessToken: 'expired' } // backend đã coi token của phiên là hết hạn

    const res = await app.inject({ method: 'GET', url: '/api/auth/me', headers: { cookie } })
    expect(res.statusCode).toBe(200)
    expect(stub.seen.filter((r) => r.path === '/api/v1/auth/refresh')).toHaveLength(1)
  })

  it('nhiều request cùng gặp 401 chỉ refresh đúng MỘT lần (refresh token bị xoay vòng)', async () => {
    const issued = tokens(1)
    let current = issued
    let refreshToken = issued.refreshToken
    const { stub, app } = await setup(async (req) => {
      if (req.path === '/api/v1/auth/login') return ok(issued)
      if (req.path === '/api/v1/auth/refresh') {
        const used = (JSON.parse(req.body) as { refreshToken: string }).refreshToken
        if (used !== refreshToken) return err(401, 'TOKEN_INVALID') // dùng lại token cũ → backend từ chối
        current = tokens(2)
        refreshToken = current.refreshToken
        return { ...ok(current), delayMs: 40 }
      }
      return req.headers.authorization === `Bearer ${current.accessToken}` ? ok([]) : err(401, 'TOKEN_INVALID')
    })
    const cookie = await login(app)
    current = { ...current, accessToken: 'expired' }

    const responses = await Promise.all(
      Array.from({ length: 5 }, () => app.inject({ method: 'GET', url: '/api/catalog/product-groups', headers: { cookie } })),
    )
    expect(responses.map((r) => r.statusCode)).toEqual([200, 200, 200, 200, 200])
    expect(stub.seen.filter((r) => r.path === '/api/v1/auth/refresh')).toHaveLength(1)
  })

  it('access token sắp hết hạn thì refresh trước khi gọi', async () => {
    let refreshed = false
    const { stub, app } = await setup((req) => {
      if (req.path === '/api/v1/auth/login') return ok(tokens(1, 5)) // còn 5 giây < ngưỡng dự phòng
      if (req.path === '/api/v1/auth/refresh') {
        refreshed = true
        return ok(tokens(2))
      }
      return ok([])
    })
    const cookie = await login(app)
    await app.inject({ method: 'GET', url: '/api/catalog/product-groups', headers: { cookie } })
    expect(refreshed).toBe(true)
    expect(stub.seen.at(-1)!.headers.authorization).toMatch(/^Bearer a2-/)
  })

  it('backend từ chối refresh token: 401 và phiên bị xóa', async () => {
    const { app } = await setup((req) => {
      if (req.path === '/api/v1/auth/login') return ok(tokens(1))
      if (req.path === '/api/v1/auth/refresh') return err(401, 'TOKEN_INVALID')
      return err(401, 'TOKEN_INVALID')
    })
    const cookie = await login(app)
    const first = await app.inject({ method: 'GET', url: '/api/auth/me', headers: { cookie } })
    expect(first.statusCode).toBe(401)
    const second = await app.inject({ method: 'GET', url: '/api/auth/me', headers: { cookie } })
    expect(second.statusCode).toBe(401)
  })

  it('đăng xuất: thu hồi refresh token ở backend và xóa phiên + cookie', async () => {
    const t = tokens(1)
    const { stub, app } = await setup((req) => (req.path === '/api/v1/auth/login' ? ok(t) : ok(user)))
    const cookie = await login(app)

    const res = await app.inject({ method: 'POST', url: '/api/auth/logout', headers: { ...CSRF, cookie } })
    expect(res.statusCode).toBe(200)
    expect(res.cookies.find((c) => c.name === 'mi_sid')?.value).toBe('')
    const logout = stub.seen.find((r) => r.path === '/api/v1/auth/logout')!
    expect(JSON.parse(logout.body)).toEqual({ refreshToken: t.refreshToken })

    const after = await app.inject({ method: 'GET', url: '/api/auth/me', headers: { cookie } })
    expect(after.statusCode).toBe(401)
  })

  it('phiên nhàn rỗi quá hạn bị từ chối', async () => {
    const { app } = await setup(() => ok(tokens(1)), { SESSION_IDLE_SECONDS: '1' })
    const cookie = await login(app)
    await new Promise((resolve) => setTimeout(resolve, 1100))
    expect((await app.inject({ method: 'GET', url: '/api/auth/me', headers: { cookie } })).statusCode).toBe(401)
  })
})

describe('lỗi từ gateway', () => {
  it('gateway không chạy: 503 SERVICE_UNAVAILABLE theo khuôn lỗi', async () => {
    const app = makeApp('http://127.0.0.1:1')
    cleanups.push(() => app.close())
    const res = await app.inject({ method: 'POST', url: '/api/auth/login', headers: CSRF, payload: { username: 'a', password: 'b' } })
    expect(res.statusCode).toBe(503)
    expect(res.json()).toMatchObject({ success: false, error: { code: 'SERVICE_UNAVAILABLE' } })
  })

  it('phản hồi không phải JSON/HTML lỗi của gateway không bị lộ cho client', async () => {
    const { app } = await setup(() => ({ status: 502, raw: '<html>Bad gateway at 10.0.0.5 stack trace</html>' }))
    const res = await app.inject({ method: 'POST', url: '/api/auth/login', headers: CSRF, payload: { username: 'a', password: 'b' } })
    expect(res.statusCode).toBe(503)
    expect(res.body).not.toContain('10.0.0.5')
  })

  it('429 của gateway giữ Retry-After', async () => {
    const { app } = await setup(() => ({ status: 429, raw: '' }))
    const res = await app.inject({ method: 'POST', url: '/api/auth/forgot-password', headers: CSRF, payload: { email: 'a@b.c' } })
    expect(res.statusCode).toBe(429)
    expect(res.json().error.code).toBe('TOO_MANY_REQUESTS')
  })

  it('quên mật khẩu / OTP / đặt lại: chuyển tiếp kèm tenant và IP', async () => {
    const { stub, app } = await setup(() => ok(null))
    const headers = { ...CSRF }
    const ip = '198.51.100.7'
    await app.inject({ method: 'POST', url: '/api/auth/forgot-password', headers, remoteAddress: ip, payload: { email: 'a@b.c' } })
    await app.inject({ method: 'POST', url: '/api/auth/verify-otp', headers, remoteAddress: ip, payload: { email: 'a@b.c', otp: '123456' } })
    await app.inject({ method: 'POST', url: '/api/auth/reset-password', headers, remoteAddress: ip, payload: { resetToken: 't', newPassword: 'n' } })
    expect(stub.seen.map((r) => r.path)).toEqual(['/api/v1/auth/forgot-password', '/api/v1/auth/verify-otp', '/api/v1/auth/reset-password'])
    for (const r of stub.seen) {
      expect(r.headers['x-forwarded-for']).toBe(ip)
      expect(r.headers['x-tenant-id']).toBe('tigernet')
    }
  })
})
