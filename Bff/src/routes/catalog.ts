import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify'
import type { ZodType } from 'zod'
import type { Ctx } from '../app.js'
import {
  customerBody,
  customerQuery,
  groupBody,
  idParam,
  isMasked,
  pageQuery,
  productBody,
  productQuery,
  supplierBody,
} from '../schemas.js'
import type { Session } from '../session.js'

type Product = { id: number; name: string; code: string; groupId: number; groupName: string; hasSerial: boolean }
type Group = { id: number; code: string; name: string; productCount: number }
type Page<T> = { content: T[]; page: number; size: number; totalElements: number; totalPages: number }

/** Số dòng tối đa của tab "Dưới ngưỡng tồn": mỗi dòng cần thêm 2 lần gọi backend nên phải có trần. */
const MAX_LOW_STOCK = 50
/** Số lần gọi song song tới gateway cho một request (gateway giới hạn 20 request/giây/người dùng). */
const CONCURRENCY = 5

export function catalogRoutes(app: FastifyInstance, ctx: Ctx): void {
  const call = (req: FastifyRequest, session: Session, method: string, path: string, extra: object = {}) =>
    ctx.gateway.call(session, method, path, { ip: req.ip, headers: ctx.forward(req), ...extra })

  // Gọi backend rồi (nếu thành công) đổi data bằng `map`. Bất kỳ lỗi nào được chuyển nguyên khuôn cho client.
  const relay = async (
    req: FastifyRequest,
    reply: FastifyReply,
    method: string,
    path: string,
    extra: object = {},
    map: (data: any) => unknown = (data) => data,
  ) => {
    const session = ctx.session(req, reply)
    if (!session) return reply
    const result = await call(req, session, method, path, extra)
    if (!result.body.success) return ctx.reply(reply, result)
    return ctx.reply(reply, { ...result, body: { ...result.body, data: map(result.body.data) } })
  }

  // CRUD chung cho một loại danh mục: chi tiết, tạo, sửa, xóa.
  const crud = (
    name: string,
    upstream: string,
    schema: ZodType<Record<string, unknown>>,
    prepare: (body: Record<string, unknown>) => Record<string, unknown> = (body) => body,
    map: (data: any) => unknown = (data) => data,
    hasDetail = true,
  ) => {
    if (hasDetail) {
      app.get(`/api/catalog/${name}/:id`, async (req, reply) => {
        const { id } = ctx.parse(idParam, req.params, reply) ?? {}
        if (id === undefined) return reply
        return relay(req, reply, 'GET', `${upstream}/${id}`, {}, map)
      })
    }
    app.post(`/api/catalog/${name}`, async (req, reply) => {
      const body = ctx.parse(schema, req.body, reply)
      if (!body) return reply
      return relay(req, reply, 'POST', upstream, { body: prepare(body) }, map)
    })
    app.put(`/api/catalog/${name}/:id`, async (req, reply) => {
      const { id } = ctx.parse(idParam, req.params, reply) ?? {}
      const body = ctx.parse(schema, req.body, reply)
      if (id === undefined || !body) return reply
      return relay(req, reply, 'PUT', `${upstream}/${id}`, { body: prepare(body) }, map)
    })
    app.delete(`/api/catalog/${name}/:id`, async (req, reply) => {
      const { id } = ctx.parse(idParam, req.params, reply) ?? {}
      if (id === undefined) return reply
      return relay(req, reply, 'DELETE', `${upstream}/${id}`)
    })
  }

  // Khi sửa: số tài khoản / CCCD đang bị che (******6789) mà gửi lại thì sẽ ghi đè số thật bằng chuỗi che.
  // Bỏ khỏi body = backend hiểu là "giữ nguyên".
  const keepMasked = (...keys: string[]) => (body: Record<string, unknown>) => {
    const copy = { ...body }
    for (const key of keys) if (isMasked(copy[key] as string | undefined)) delete copy[key]
    return copy
  }

  // ---- Nhóm sản phẩm (backend trả cả danh sách; BFF sắp xếp + phân trang để FE dùng chung khuôn với các loại khác)
  app.get('/api/catalog/product-groups', async (req, reply) => {
    const q = ctx.parse(pageQuery, req.query, reply)
    if (!q) return reply
    return relay(req, reply, 'GET', '/api/v1/product-groups', { query: { keyword: q.keyword } }, (list: Group[]) =>
      paginate(sortGroups(list, q.sort), q.page, q.size),
    )
  })
  // Backend không có API chi tiết nhóm.
  crud('product-groups', '/api/v1/product-groups', groupBody, undefined, undefined, false)

  // Danh sách nhóm cho ô chọn nhóm (form sản phẩm, bộ lọc): FE cần id, backend nhận groupId.
  app.get('/api/catalog/lookups', async (req, reply) =>
    relay(req, reply, 'GET', '/api/v1/product-groups', {}, (list: Group[]) => ({
      groups: list.map(({ id, code, name }) => ({ id, code, name })),
    })),
  )

  // ---- Nhà cung cấp, khách hàng: backend đã phân trang/lọc/sắp xếp, chuyển tiếp nguyên khuôn
  app.get('/api/catalog/suppliers', async (req, reply) => {
    const q = ctx.parse(pageQuery, req.query, reply)
    if (!q) return reply
    return relay(req, reply, 'GET', '/api/v1/suppliers', { query: q })
  })
  crud('suppliers', '/api/v1/suppliers', supplierBody, keepMasked('bankAccountNo'))

  app.get('/api/catalog/customers', async (req, reply) => {
    const q = ctx.parse(customerQuery, req.query, reply)
    if (!q) return reply
    return relay(req, reply, 'GET', '/api/v1/customers', { query: q })
  })
  crud('customers', '/api/v1/customers', customerBody, keepMasked('idCardNo'))

  // ---- Sản phẩm: ghép thêm tồn khả dụng từ inventory-service và hỗ trợ tab "Dưới ngưỡng tồn"
  crud('products', '/api/v1/products', productBody, (body) => body, toRow)

  app.get('/api/catalog/products', async (req, reply) => {
    const q = ctx.parse(productQuery, req.query, reply)
    if (!q) return reply
    const session = ctx.session(req, reply)
    if (!session) return reply

    const hasSerial = q.tab === 'serial' ? true : q.hasSerial === undefined ? undefined : q.hasSerial === 'true'
    if (q.tab === 'low-stock') return lowStock(req, reply, session, { ...q, hasSerial })

    const result = await call(req, session, 'GET', '/api/v1/products', {
      query: { keyword: q.keyword, groupId: q.groupId, hasSerial, page: q.page, size: q.size, sort: q.sort },
    })
    if (!result.body.success) return ctx.reply(reply, result)
    const page = result.body.data as Page<Product>
    const content = await withStock(req, session, page.content)
    return ctx.reply(reply, { ...result, body: { ...result.body, data: { ...page, content } } })
  })

  async function lowStock(
    req: FastifyRequest,
    reply: FastifyReply,
    session: Session,
    q: { keyword?: string; groupId?: number; hasSerial?: boolean; page: number; size: number },
  ) {
    const low = await call(req, session, 'GET', '/api/v1/stocks/low')
    if (!low.body.success) return ctx.reply(reply, low)
    const lowRows = Array.isArray(low.body.data) ? (low.body.data as { productId: number }[]) : []
    const allIds = [...new Set(lowRows.map((row) => row.productId))].sort((a, b) => a - b)
    const ids = allIds.slice(0, MAX_LOW_STOCK)

    const fetched = await mapLimit(ids, (id) => call(req, session, 'GET', `/api/v1/products/${id}`))
    const failure = fetched.find((r) => r.status !== 200 && r.status !== 404)
    if (failure) return ctx.reply(reply, failure)

    const keyword = q.keyword?.toLocaleLowerCase('vi')
    const products = fetched
      .filter((r) => r.status === 200)
      .map((r) => r.body.data as Product)
      .filter(
        (p) =>
          (!keyword || p.name.toLocaleLowerCase('vi').includes(keyword) || p.code.toLocaleLowerCase('vi').includes(keyword)) &&
          (q.groupId === undefined || p.groupId === q.groupId) &&
          (q.hasSerial === undefined || p.hasSerial === q.hasSerial),
      )
      .sort((a, b) => a.name.localeCompare(b.name, 'vi'))
    const page = paginate(products, q.page, q.size)
    const content = await withStock(req, session, page.content)
    return ctx.reply(reply, {
      status: 200,
      body: { success: true, data: { ...page, content }, meta: { truncated: allIds.length > MAX_LOW_STOCK } },
    })
  }

  // Tồn khả dụng của từng sản phẩm. inventory-service lỗi/quá tải thì để null (FE hiện "—") chứ không làm hỏng cả danh sách.
  async function withStock(req: FastifyRequest, session: Session, products: Product[]) {
    return mapLimit(products, async (product) => {
      const stock = await call(req, session, 'GET', `/api/v1/stocks/products/${product.id}`, { headers: {} })
      const available = stock.status === 200 ? (stock.body.data as { totals?: { available?: number } })?.totals?.available : undefined
      return toRow(product, typeof available === 'number' ? available : null)
    })
  }

}

/** Dòng sản phẩm cho FE: giữ trường của backend, thêm `group` (tên nhóm) và `stockAvailable`. */
function toRow(product: Product, stockAvailable?: number | null) {
  return { ...product, group: product.groupName, ...(stockAvailable === undefined ? {} : { stockAvailable }) }
}

function paginate<T>(list: T[], page: number, size: number): Page<T> {
  const totalPages = Math.max(1, Math.ceil(list.length / size))
  return { content: list.slice(page * size, (page + 1) * size), page, size, totalElements: list.length, totalPages }
}

function sortGroups<T extends { name: string; code: string; productCount: number }>(list: T[], sort?: string): T[] {
  const [field = 'name', direction = 'asc'] = (sort ?? '').split(',')
  const key = field === 'code' || field === 'productCount' ? field : 'name'
  const factor = direction === 'desc' ? -1 : 1
  return [...list].sort((a, b) => {
    const x = a[key as keyof T]
    const y = b[key as keyof T]
    return factor * (typeof x === 'number' && typeof y === 'number' ? x - y : String(x).localeCompare(String(y), 'vi'))
  })
}

/** map song song nhưng tối đa CONCURRENCY tác vụ cùng lúc, giữ nguyên thứ tự kết quả. */
async function mapLimit<T, R>(items: T[], fn: (item: T) => Promise<R>): Promise<R[]> {
  const results = new Array<R>(items.length)
  let next = 0
  const worker = async () => {
    while (next < items.length) {
      const index = next++
      results[index] = await fn(items[index] as T)
    }
  }
  await Promise.all(Array.from({ length: Math.min(CONCURRENCY, items.length) }, worker))
  return results
}
