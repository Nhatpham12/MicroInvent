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

const warehouses = ok({
  content: [
    { id: 1, code: 'HN01', name: 'Kho Hà Nội', totalQty: 9 },
    { id: 2, code: 'HCM01', name: 'Kho HCM', totalQty: 0 },
  ],
  page: 0,
  size: 100,
  totalElements: 2,
  totalPages: 1,
})
const receipt = (id: number, extra: object = {}) => ({
  id,
  code: `PNK-${id}`,
  warehouseId: 1,
  sourceType: 'SUPPLIER',
  supplierId: 7,
  customerId: null,
  status: 'DRAFT',
  lines: null,
  ...extra,
})

describe('phiếu nhập', () => {
  it('danh sách: chuyển bộ lọc sang backend và ghép tên kho, NCC (mỗi NCC gọi 1 lần)', async () => {
    const { stub, app, cookie } = await setup({
      '/api/v1/receipts': ok({ content: [receipt(1), receipt(2, { warehouseId: 2 })], page: 0, size: 20, totalElements: 2, totalPages: 1 }),
      '/api/v1/warehouses': warehouses,
      '/api/v1/suppliers/7': ok({ id: 7, name: 'Công ty An Phát', bankAccountNo: '******6789' }),
    })
    const res = await app.inject({
      method: 'GET',
      url: '/api/receipts?status=DRAFT&warehouseId=1&from=2026-11-01&to=2026-11-30&q=HD-01&sort=receiptDate,desc',
      headers: { cookie },
    })
    expect(res.statusCode).toBe(200)
    const rows = res.json().data.content
    expect(rows[0]).toMatchObject({ id: 1, warehouse: { id: 1, code: 'HN01', name: 'Kho Hà Nội' }, supplierName: 'Công ty An Phát', customerName: null })
    expect(rows[1].warehouse).toMatchObject({ code: 'HCM01' })
    expect(rows[0].warehouse).not.toHaveProperty('totalQty')

    const list = stub.seen.find((s) => s.path.startsWith('/api/v1/receipts'))!.path
    for (const part of ['status=DRAFT', 'warehouseId=1', 'from=2026-11-01', 'to=2026-11-30', 'q=HD-01', 'sort=receiptDate%2Cdesc']) {
      expect(list).toContain(part)
    }
    expect(stub.seen.filter((s) => s.path === '/api/v1/suppliers/7')).toHaveLength(1)
  })

  it('NCC / kho lỗi thì tên = null, danh sách vẫn trả về', async () => {
    const { app, cookie } = await setup({
      '/api/v1/receipts': ok({ content: [receipt(1)], page: 0, size: 20, totalElements: 1, totalPages: 1 }),
      '/api/v1/warehouses': err(503, 'SERVICE_UNAVAILABLE'),
      '/api/v1/suppliers/7': err(503, 'SERVICE_UNAVAILABLE'),
    })
    const res = await app.inject({ method: 'GET', url: '/api/receipts', headers: { cookie } })
    expect(res.statusCode).toBe(200)
    expect(res.json().data.content[0]).toMatchObject({ warehouse: null, supplierName: null })
  })

  it('bộ lọc sai kiểu bị chặn ở BFF, không gọi backend', async () => {
    const { stub, app, cookie } = await setup({})
    const res = await app.inject({ method: 'GET', url: '/api/receipts?status=DROP&from=1/11/2026', headers: { cookie } })
    expect(res.statusCode).toBe(400)
    expect(res.json().error.code).toBe('VALIDATION_ERROR')
    expect(stub.seen.some((s) => s.path.startsWith('/api/v1/receipts'))).toBe(false)
  })

  it('chi tiết: dòng phiếu có mã / tên / đơn vị lấy từ snapshot sản phẩm', async () => {
    const { app, cookie } = await setup({
      '/api/v1/receipts/5': ok(
        receipt(5, {
          sourceType: 'RETAIL_CUSTOMER',
          supplierId: null,
          customerId: 3,
          lines: [{ id: 1, productId: 9, product: { code: 'SP9', name: 'Máy khoan', unit: 'Cái', hasSerial: true }, qty: 1 }],
        }),
      ),
      '/api/v1/warehouses': warehouses,
      '/api/v1/customers/3': ok({ id: 3, name: 'Nguyễn Văn B' }),
    })
    const res = await app.inject({ method: 'GET', url: '/api/receipts/5', headers: { cookie } })
    expect(res.statusCode).toBe(200)
    expect(res.json().data).toMatchObject({
      customerName: 'Nguyễn Văn B',
      supplierName: null,
      lines: [{ productId: 9, productCode: 'SP9', productName: 'Máy khoan', unit: 'Cái' }],
    })
  })

  it('tạo phiếu: chỉ gửi trường backend nhận, giữ nguyên lỗi theo trường của backend', async () => {
    const { stub, app, cookie } = await setup({
      '/api/v1/receipts': {
        status: 400,
        body: { success: false, error: { code: 'VALIDATION_ERROR', message: 'Dữ liệu không hợp lệ', details: { lines: 'Sản phẩm 9 không tồn tại' } } },
      },
    })
    const res = await app.inject({
      method: 'POST',
      url: '/api/receipts',
      headers: { cookie, ...CSRF },
      payload: { warehouseId: 1, supplierId: 7, vatRate: '10', status: 'CONFIRMED', lines: [{ productId: 9, qty: 2, unitPrice: 100, hack: 1 }] },
    })
    expect(res.statusCode).toBe(400)
    expect(res.json().error.details).toEqual({ lines: 'Sản phẩm 9 không tồn tại' })
    const sent = JSON.parse(stub.seen.find((s) => s.method === 'POST' && s.path === '/api/v1/receipts')!.body)
    expect(sent).not.toHaveProperty('status')
    expect(sent.lines[0]).toEqual({ productId: 9, qty: 2, unitPrice: 100 })
  })

  it('xác nhận / hủy gọi đúng API; thiếu header CSRF thì bị chặn', async () => {
    const { stub, app, cookie } = await setup({
      '/api/v1/receipts/5/confirm': ok(receipt(5, { status: 'CONFIRMED' })),
      '/api/v1/receipts/5/cancel': ok(receipt(5, { status: 'CANCELLED' })),
      '/api/v1/warehouses': warehouses,
      '/api/v1/suppliers/7': ok({ id: 7, name: 'An Phát' }),
    })
    const confirm = await app.inject({ method: 'POST', url: '/api/receipts/5/confirm', headers: { cookie, ...CSRF } })
    expect(confirm.json().data).toMatchObject({ status: 'CONFIRMED', supplierName: 'An Phát' })
    const cancel = await app.inject({ method: 'POST', url: '/api/receipts/5/cancel', headers: { cookie, ...CSRF } })
    expect(cancel.json().data.status).toBe('CANCELLED')

    const blocked = await app.inject({ method: 'POST', url: '/api/receipts/5/confirm', headers: { cookie } })
    expect(blocked.statusCode).toBe(403)
    expect(stub.seen.filter((s) => s.path === '/api/v1/receipts/5/confirm')).toHaveLength(1)
  })

  it('lookups trả danh sách kho rút gọn; chưa đăng nhập thì 401', async () => {
    const { app, cookie } = await setup({ '/api/v1/warehouses': warehouses })
    const res = await app.inject({ method: 'GET', url: '/api/receipts/lookups', headers: { cookie } })
    expect(res.json().data.warehouses).toEqual([
      { id: 1, code: 'HN01', name: 'Kho Hà Nội' },
      { id: 2, code: 'HCM01', name: 'Kho HCM' },
    ])
    const anon = await app.inject({ method: 'GET', url: '/api/receipts/lookups' })
    expect(anon.statusCode).toBe(401)
  })
})
