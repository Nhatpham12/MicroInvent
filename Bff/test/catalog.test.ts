import { afterEach, describe, expect, it } from 'vitest'
import { CSRF, err, login, makeApp, ok, startStub, tokens } from './helpers.js'
import type { Handler, Seen } from './helpers.js'

const cleanups: Array<() => Promise<unknown>> = []
afterEach(async () => {
  while (cleanups.length) await cleanups.pop()!()
})

/** Gateway giả: login luôn thành công, các đường dẫn còn lại do `routes` quyết định (khớp theo pathname). */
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

const product = (id: number, name: string, extra: object = {}) => ({
  id,
  code: `SP${id}`,
  name,
  groupId: 2,
  groupName: 'Phụ kiện',
  hasSerial: true,
  ...extra,
})
const page = (content: unknown[]) => ({ content, page: 0, size: 7, totalElements: content.length, totalPages: 1 })

describe('sản phẩm', () => {
  it('ghép tồn khả dụng và tên nhóm; inventory lỗi thì tồn = null, danh sách vẫn trả về', async () => {
    const { app, cookie } = await setup({
      '/api/v1/products': ok(page([product(1, 'Cáp'), product(2, 'Chuột')])),
      '/api/v1/stocks/products/1': ok({ totals: { available: 5 } }),
      '/api/v1/stocks/products/2': err(503, 'SERVICE_UNAVAILABLE'),
    })
    const res = await app.inject({ method: 'GET', url: '/api/catalog/products?size=7', headers: { cookie } })
    expect(res.statusCode).toBe(200)
    const rows = res.json().data.content
    expect(rows[0]).toMatchObject({ id: 1, group: 'Phụ kiện', stockAvailable: 5 })
    expect(rows[1]).toMatchObject({ id: 2, stockAvailable: null })
    expect(res.json().data).toMatchObject({ page: 0, totalElements: 2, totalPages: 1 })
  })

  it('tab "Có serial" và bộ lọc được đổi sang tham số của backend', async () => {
    const { stub, app, cookie } = await setup({ '/api/v1/products': ok(page([])) })
    await app.inject({
      method: 'GET',
      url: '/api/catalog/products?tab=serial&keyword=cap&groupId=2&page=1&size=7&sort=name,desc',
      headers: { cookie },
    })
    const path = stub.seen.at(-1)!.path
    expect(path).toContain('hasSerial=true')
    expect(path).toContain('keyword=cap')
    expect(path).toContain('groupId=2')
    expect(path).toContain('page=1')
    expect(path).toContain('sort=name%2Cdesc')
  })

  it('tab "Dưới ngưỡng tồn": gộp sản phẩm trùng ở nhiều kho, lọc theo từ khóa, sắp theo tên, phân trang', async () => {
    const { app, cookie } = await setup({
      '/api/v1/stocks/low': ok([
        { productId: 2, warehouseId: 1, available: 1, minStock: 5, shortage: 4 },
        { productId: 2, warehouseId: 2, available: 0, minStock: 5, shortage: 5 },
        { productId: 1, warehouseId: 1, available: 2, minStock: 5, shortage: 3 },
        { productId: 3, warehouseId: 1, available: 0, minStock: 5, shortage: 5 },
      ]),
      '/api/v1/products/1': ok(product(1, 'Chuột')),
      '/api/v1/products/2': ok(product(2, 'Bàn phím')),
      '/api/v1/products/3': err(404, 'NOT_FOUND'), // đã xóa mềm: bỏ qua
      '/api/v1/stocks/products/1': ok({ totals: { available: 2 } }),
      '/api/v1/stocks/products/2': ok({ totals: { available: 1 } }),
    })
    const all = await app.inject({ method: 'GET', url: '/api/catalog/products?tab=low-stock&size=7', headers: { cookie } })
    expect(all.statusCode).toBe(200)
    expect(all.json().data.content.map((r: { name: string }) => r.name)).toEqual(['Bàn phím', 'Chuột'])
    expect(all.json().data.totalElements).toBe(2)
    expect(all.json().meta).toEqual({ truncated: false })

    const filtered = await app.inject({ method: 'GET', url: '/api/catalog/products?tab=low-stock&keyword=chu', headers: { cookie } })
    expect(filtered.json().data.content.map((r: { name: string }) => r.name)).toEqual(['Chuột'])

    const second = await app.inject({ method: 'GET', url: '/api/catalog/products?tab=low-stock&size=1&page=1', headers: { cookie } })
    expect(second.json().data).toMatchObject({ page: 1, totalPages: 2, totalElements: 2 })
    expect(second.json().data.content).toHaveLength(1)
  })

  it('tab "Dưới ngưỡng tồn" khi inventory-service lỗi: báo lỗi rõ ràng, không trả danh sách rỗng', async () => {
    const { app, cookie } = await setup({ '/api/v1/stocks/low': err(503, 'SERVICE_UNAVAILABLE') })
    const res = await app.inject({ method: 'GET', url: '/api/catalog/products?tab=low-stock', headers: { cookie } })
    expect(res.statusCode).toBe(503)
    expect(res.json().error.code).toBe('SERVICE_UNAVAILABLE')
  })

  it('size vượt trần bị 400 và không gọi backend', async () => {
    const { stub, app, cookie } = await setup({})
    const before = stub.seen.length
    const res = await app.inject({ method: 'GET', url: '/api/catalog/products?size=500', headers: { cookie } })
    expect(res.statusCode).toBe(400)
    expect(res.json().error.code).toBe('VALIDATION_ERROR')
    expect(stub.seen).toHaveLength(before)
  })

  it('tạo sản phẩm: chỉ chuyển trường backend nhận, lỗi validation của backend đi nguyên khuôn tới FE', async () => {
    const { stub, app, cookie } = await setup({
      '/api/v1/products': () => err(400, 'VALIDATION_ERROR', 'Dữ liệu không hợp lệ'),
    })
    const res = await app.inject({
      method: 'POST',
      url: '/api/catalog/products',
      headers: { ...CSRF, cookie },
      payload: { code: 'SP9', name: 'X', groupId: 2, unit: 'Cái', role: 'ADMIN' },
    })
    expect(res.statusCode).toBe(400)
    expect(res.json().error.code).toBe('VALIDATION_ERROR')
    const sent = JSON.parse(stub.seen.at(-1)!.body)
    expect(sent).toEqual({ code: 'SP9', name: 'X', groupId: 2, unit: 'Cái' })
  })

  it('kiểu dữ liệu sai bị chặn ở BFF (groupId là chuỗi)', async () => {
    const { app, cookie } = await setup({})
    const res = await app.inject({
      method: 'POST',
      url: '/api/catalog/products',
      headers: { ...CSRF, cookie },
      payload: { code: 'SP9', groupId: 'abc' },
    })
    expect(res.statusCode).toBe(400)
    expect(res.json().error.details).toHaveProperty('groupId')
  })
})

describe('nhóm sản phẩm', () => {
  const groups = [
    { id: 1, code: 'NSP-01', name: 'Mạng', productCount: 3 },
    { id: 2, code: 'NSP-02', name: 'Lưu trữ', productCount: 9 },
    { id: 3, code: 'NSP-03', name: 'Phụ kiện', productCount: 1 },
  ]

  it('sắp xếp và phân trang phía BFF (backend trả cả danh sách)', async () => {
    const { app, cookie } = await setup({ '/api/v1/product-groups': ok(groups) })
    const res = await app.inject({ method: 'GET', url: '/api/catalog/product-groups?sort=name,desc&size=2&page=1', headers: { cookie } })
    expect(res.json().data).toMatchObject({ page: 1, size: 2, totalElements: 3, totalPages: 2 })
    expect(res.json().data.content.map((g: { name: string }) => g.name)).toEqual(['Lưu trữ'])
  })

  it('lookups chỉ trả id, mã, tên', async () => {
    const { app, cookie } = await setup({ '/api/v1/product-groups': ok(groups) })
    const res = await app.inject({ method: 'GET', url: '/api/catalog/lookups', headers: { cookie } })
    expect(res.json().data.groups[0]).toEqual({ id: 1, code: 'NSP-01', name: 'Mạng' })
  })
})

describe('nhà cung cấp và khách hàng', () => {
  it('sửa NCC: số tài khoản đang bị che không được gửi lại (tránh ghi đè số thật); số mới được gửi', async () => {
    const { stub, app, cookie } = await setup({ '/api/v1/suppliers/7': ok({ id: 7 }) })
    const put = (bankAccountNo: string) =>
      app.inject({
        method: 'PUT',
        url: '/api/catalog/suppliers/7',
        headers: { ...CSRF, cookie },
        payload: { name: 'NCC', taxCode: '0101234567', bankAccountNo, isAdmin: true },
      })

    await put('******6789')
    expect(JSON.parse(stub.seen.at(-1)!.body)).toEqual({ name: 'NCC', taxCode: '0101234567' })

    await put('123456789')
    expect(JSON.parse(stub.seen.at(-1)!.body)).toEqual({ name: 'NCC', taxCode: '0101234567', bankAccountNo: '123456789' })
  })

  it('sửa khách hàng: CCCD bị che không gửi lại; lọc loại khách được chuyển tiếp', async () => {
    const { stub, app, cookie } = await setup({
      '/api/v1/customers/3': ok({ id: 3 }),
      '/api/v1/customers': ok(page([])),
    })
    await app.inject({
      method: 'PUT',
      url: '/api/catalog/customers/3',
      headers: { ...CSRF, cookie },
      payload: { name: 'KH', customerType: 'BUSINESS', idCardNo: '********1234' },
    })
    expect(JSON.parse(stub.seen.at(-1)!.body)).toEqual({ name: 'KH', customerType: 'BUSINESS' })

    await app.inject({ method: 'GET', url: '/api/catalog/customers?customerType=RETAIL&keyword=an', headers: { cookie } })
    expect(stub.seen.at(-1)!.path).toContain('customerType=RETAIL')
  })

  it('loại khách không hợp lệ bị 400', async () => {
    const { app, cookie } = await setup({})
    const res = await app.inject({ method: 'GET', url: '/api/catalog/customers?customerType=VIP', headers: { cookie } })
    expect(res.statusCode).toBe(400)
  })

  it('xóa: id không phải số dương bị 400; lỗi 403 của backend được giữ nguyên', async () => {
    const { app, cookie } = await setup({ '/api/v1/suppliers/5': err(403, 'FORBIDDEN', 'Không có quyền') })
    const bad = await app.inject({ method: 'DELETE', url: '/api/catalog/suppliers/abc', headers: { ...CSRF, cookie } })
    expect(bad.statusCode).toBe(400)
    const denied = await app.inject({ method: 'DELETE', url: '/api/catalog/suppliers/5', headers: { ...CSRF, cookie } })
    expect(denied.statusCode).toBe(403)
    expect(denied.json().error.code).toBe('FORBIDDEN')
  })

  it('xóa không có header CSRF bị 403 ngay ở BFF', async () => {
    const { stub, app, cookie } = await setup({})
    const before = stub.seen.length
    const res = await app.inject({ method: 'DELETE', url: '/api/catalog/suppliers/5', headers: { cookie } })
    expect(res.statusCode).toBe(403)
    expect(stub.seen).toHaveLength(before)
  })
})

describe('thông báo', () => {
  it('số cảnh báo chưa đọc', async () => {
    const { app, cookie } = await setup({ '/api/v1/notifications/unread-count': ok({ count: 3 }) })
    const res = await app.inject({ method: 'GET', url: '/api/notifications/unread-count', headers: { cookie } })
    expect(res.json().data).toEqual({ count: 3 })
  })
})
