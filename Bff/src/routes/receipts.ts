import type { FastifyInstance, FastifyRequest } from 'fastify'
import type { Ctx } from '../app.js'
import { idParam, receiptBody, receiptQuery } from '../schemas.js'
import type { Session } from '../session.js'
import { mapLimit } from '../util.js'
import type { Page } from '../util.js'
import { makeRelay } from './relay.js'
import { loadWarehouses, warehouseOf } from './warehouses.js'

type Line = { product?: { code?: string; name?: string; unit?: string } | null } & Record<string, unknown>
type Receipt = {
  warehouseId: number
  supplierId?: number | null
  customerId?: number | null
  lines?: Line[] | null
} & Record<string, unknown>

/**
 * Phiếu nhập kho (màn /receipts). procurement-service chỉ lưu id kho / NCC / khách, nên BFF ghép thêm mã + tên
 * để FE không phải gọi thêm 3 service. Phần ghép nào lỗi thì để null, phiếu vẫn trả về.
 */
export function receiptRoutes(app: FastifyInstance, ctx: Ctx): void {
  const { call, relay } = makeRelay(ctx)

  // Tên NCC / khách cho các id có trong danh sách (mỗi id gọi 1 lần, tối đa 5 lần song song).
  async function partnerNames(
    req: FastifyRequest,
    session: Session,
    kind: 'suppliers' | 'customers',
    ids: (number | null | undefined)[],
  ) {
    const unique = [...new Set(ids.filter((id): id is number => typeof id === 'number'))]
    const names = await mapLimit(unique, async (id) => {
      const result = await call(req, session, 'GET', `/api/v1/${kind}/${id}`, { headers: {} })
      return result.body.success ? ((result.body.data as { name?: string } | undefined)?.name ?? null) : null
    })
    return new Map(unique.map((id, i) => [id, names[i] ?? null]))
  }

  async function enrich(req: FastifyRequest, session: Session, receipts: Receipt[]) {
    const [warehouses, suppliers, customers] = await Promise.all([
      loadWarehouses(call, req, session),
      partnerNames(req, session, 'suppliers', receipts.map((r) => r.supplierId)),
      partnerNames(req, session, 'customers', receipts.map((r) => r.customerId)),
    ])
    return receipts.map((r) => ({
      ...r,
      warehouse: warehouseOf(warehouses, r.warehouseId),
      supplierName: r.supplierId != null ? (suppliers.get(r.supplierId) ?? null) : null,
      customerName: r.customerId != null ? (customers.get(r.customerId) ?? null) : null,
      // Dòng phiếu: đưa mã / tên / đơn vị trong snapshot sản phẩm ra ngoài để FE dùng thẳng.
      lines:
        r.lines?.map((l) => ({
          ...l,
          productCode: l.product?.code ?? null,
          productName: l.product?.name ?? null,
          unit: l.product?.unit ?? null,
        })) ?? null,
    }))
  }

  const one = (req: FastifyRequest) => async (data: Receipt, session: Session) => (await enrich(req, session, [data]))[0]

  app.get('/api/receipts', async (req, reply) => {
    const q = ctx.parse(receiptQuery, req.query, reply)
    if (!q) return reply
    return relay(req, reply, 'GET', '/api/v1/receipts', { query: q }, async (page: Page<Receipt>, session) => ({
      ...page,
      content: await enrich(req, session, page.content),
    }))
  })

  // Ô chọn kho của form phiếu (NCC / khách / sản phẩm dùng API catalog có tìm kiếm).
  app.get('/api/receipts/lookups', async (req, reply) => {
    const session = ctx.session(req, reply)
    if (!session) return reply
    return reply.send({ success: true, data: { warehouses: (await loadWarehouses(call, req, session)) ?? [] } })
  })

  app.get('/api/receipts/:id', async (req, reply) => {
    const { id } = ctx.parse(idParam, req.params, reply) ?? {}
    if (id === undefined) return reply
    return relay(req, reply, 'GET', `/api/v1/receipts/${id}`, {}, one(req))
  })

  app.post('/api/receipts', async (req, reply) => {
    const body = ctx.parse(receiptBody, req.body, reply)
    if (!body) return reply
    return relay(req, reply, 'POST', '/api/v1/receipts', { body }, one(req))
  })

  app.put('/api/receipts/:id', async (req, reply) => {
    const { id } = ctx.parse(idParam, req.params, reply) ?? {}
    const body = ctx.parse(receiptBody, req.body, reply)
    if (id === undefined || !body) return reply
    return relay(req, reply, 'PUT', `/api/v1/receipts/${id}`, { body }, one(req))
  })

  // Xác nhận (cộng tồn) / hủy (đảo tồn nếu đã xác nhận).
  for (const action of ['confirm', 'cancel'] as const) {
    app.post(`/api/receipts/:id/${action}`, async (req, reply) => {
      const { id } = ctx.parse(idParam, req.params, reply) ?? {}
      if (id === undefined) return reply
      return relay(req, reply, 'POST', `/api/v1/receipts/${id}/${action}`, {}, one(req))
    })
  }
}
