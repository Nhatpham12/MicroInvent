import { randomUUID } from 'node:crypto'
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
    const route = routes[req.path.split('?')[0]!]
    if (!route) return err(404, 'NOT_FOUND')
    return typeof route === 'function' ? route(req) : route
  })
  const app = makeApp(stub.url)
  cleanups.push(() => app.close(), stub.close)
  const cookie = await login(app)
  return { stub, app, cookie }
}

const warehouses = ok({ content: [{ id: 1, code: 'HN01', name: 'Kho Hà Nội' }, { id: 2, code: 'HCM01', name: 'Kho HCM' }] })
const detail = {
  id: 4,
  username: 'thukho.hn',
  role: 'STOREKEEPER',
  active: true,
  warehouses: [
    { warehouseId: 1, canWrite: true },
    { warehouseId: 2, canWrite: false },
  ],
  defaultWarehouseId: 1,
}

describe('người dùng', () => {
  it('danh sách: chuyển bộ lọc sang backend và ghép kho mặc định', async () => {
    const { stub, app, cookie } = await setup({
      '/api/v1/users': ok({
        content: [
          { id: 1, username: 'admin', defaultWarehouseId: 2 },
          { id: 2, username: 'x', defaultWarehouseId: null },
        ],
        page: 0,
        size: 20,
        totalElements: 2,
        totalPages: 1,
      }),
      '/api/v1/warehouses': warehouses,
    })
    const res = await app.inject({ method: 'GET', url: '/api/users?keyword=an&role=ADMIN&active=true&warehouseId=2', headers: { cookie } })
    expect(res.statusCode).toBe(200)
    const rows = res.json().data.content
    expect(rows[0].defaultWarehouse).toEqual({ id: 2, code: 'HCM01', name: 'Kho HCM' })
    expect(rows[1].defaultWarehouse).toBeNull()
    const path = stub.seen.find((s) => s.path.startsWith('/api/v1/users'))!.path
    for (const part of ['keyword=an', 'role=ADMIN', 'active=true', 'warehouseId=2']) expect(path).toContain(part)
  })

  it('vai trò sai định dạng bị chặn ở BFF', async () => {
    const { app, cookie } = await setup({})
    const res = await app.inject({ method: 'GET', url: '/api/users?role=admin;drop', headers: { cookie } })
    expect(res.statusCode).toBe(400)
  })

  it('chi tiết: kho được gán kèm mã / tên', async () => {
    const { app, cookie } = await setup({ '/api/v1/users/4': ok(detail), '/api/v1/warehouses': warehouses })
    const res = await app.inject({ method: 'GET', url: '/api/users/4', headers: { cookie } })
    expect(res.json().data).toMatchObject({
      defaultWarehouse: { code: 'HN01' },
      warehouses: [
        { warehouseId: 1, canWrite: true, warehouse: { code: 'HN01', name: 'Kho Hà Nội' } },
        { warehouseId: 2, canWrite: false, warehouse: { code: 'HCM01' } },
      ],
    })
  })

  it('tạo người dùng: bỏ trường lạ, chuyển nguyên dữ liệu cho backend, giữ nguyên 403 của backend', async () => {
    const { stub, app, cookie } = await setup({
      '/api/v1/users': { status: 403, body: { success: false, error: { code: 'FORBIDDEN', message: 'Không có quyền' } } },
    })
    const input = { username: 'a.b', email: 'a@b.vn', fullName: 'A', role: 'SALES', password: randomUUID() }
    const res = await app.inject({
      method: 'POST',
      url: '/api/users',
      headers: { cookie, ...CSRF },
      payload: { ...input, id: 99, active: false },
    })
    expect(res.statusCode).toBe(403)
    const sent = JSON.parse(stub.seen.find((s) => s.method === 'POST' && s.path === '/api/v1/users')!.body)
    expect(sent).toEqual(input)
  })

  it('đổi trạng thái, gán kho, đặt lại mật khẩu gọi đúng API của identity-service', async () => {
    const { stub, app, cookie } = await setup({
      '/api/v1/users/4/status': ok({ ...detail, active: false }),
      '/api/v1/users/4/warehouses': ok(detail),
      '/api/v1/users/4/reset-password': ok(null),
      '/api/v1/warehouses': warehouses,
    })
    const status = await app.inject({ method: 'PATCH', url: '/api/users/4/status', headers: { cookie, ...CSRF }, payload: { active: false } })
    expect(status.json().data.active).toBe(false)
    const assign = await app.inject({
      method: 'PUT',
      url: '/api/users/4/warehouses',
      headers: { cookie, ...CSRF },
      payload: { warehouses: [{ warehouseId: 1, canWrite: true }], defaultWarehouseId: 1 },
    })
    expect(assign.statusCode).toBe(200)
    const reset = await app.inject({
      method: 'POST',
      url: '/api/users/4/reset-password',
      headers: { cookie, ...CSRF },
      payload: { newPassword: randomUUID() },
    })
    expect(reset.statusCode).toBe(200)
    expect(stub.seen.map((s) => `${s.method} ${s.path.split('?')[0]}`)).toEqual(
      expect.arrayContaining(['PATCH /api/v1/users/4/status', 'PUT /api/v1/users/4/warehouses', 'POST /api/v1/users/4/reset-password']),
    )
  })

  it('lookups: vai trò rút gọn (không lộ danh sách quyền) + kho', async () => {
    const { app, cookie } = await setup({
      '/api/v1/roles': ok([{ id: 1, code: 'ADMIN', name: 'Quản trị', allWarehouses: true, permissions: [{ code: 'X', description: 'y' }] }]),
      '/api/v1/warehouses': warehouses,
    })
    const res = await app.inject({ method: 'GET', url: '/api/users/lookups', headers: { cookie } })
    expect(res.json().data).toEqual({
      roles: [{ id: 1, code: 'ADMIN', name: 'Quản trị', allWarehouses: true }],
      warehouses: [
        { id: 1, code: 'HN01', name: 'Kho Hà Nội' },
        { id: 2, code: 'HCM01', name: 'Kho HCM' },
      ],
    })
  })
})
