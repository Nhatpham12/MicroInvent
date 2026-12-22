import type { FastifyInstance, FastifyRequest } from 'fastify'
import type { Ctx } from '../app.js'
import {
  assignWarehousesBody,
  idParam,
  resetPasswordBody,
  userCreateBody,
  userQuery,
  userStatusBody,
  userUpdateBody,
} from '../schemas.js'
import type { Session } from '../session.js'
import type { Page } from '../util.js'
import { makeRelay } from './relay.js'
import { loadWarehouses, warehouseOf } from './warehouses.js'
import type { WarehouseRef } from './warehouses.js'

type User = {
  defaultWarehouseId?: number | null
  warehouses?: { warehouseId: number; canWrite: boolean }[] | null
} & Record<string, unknown>
type Role = { id: number; code: string; name: string; allWarehouses: boolean }

/** Người dùng & phân quyền (màn /admin/users). Quyền do identity-service kiểm; BFF chỉ ghép mã / tên kho. */
export function userRoutes(app: FastifyInstance, ctx: Ctx): void {
  const { call, relay } = makeRelay(ctx)

  const withWarehouses = (user: User, list: WarehouseRef[] | undefined) => ({
    ...user,
    defaultWarehouse: warehouseOf(list, user.defaultWarehouseId),
    ...(user.warehouses
      ? { warehouses: user.warehouses.map((w) => ({ ...w, warehouse: warehouseOf(list, w.warehouseId) })) }
      : {}),
  })

  // Chi tiết người dùng (sau khi đọc / tạo / sửa) kèm kho.
  const detail = (req: FastifyRequest) => async (user: User, session: Session) =>
    withWarehouses(user, await loadWarehouses(call, req, session))

  app.get('/api/users', async (req, reply) => {
    const q = ctx.parse(userQuery, req.query, reply)
    if (!q) return reply
    return relay(req, reply, 'GET', '/api/v1/users', { query: q }, async (page: Page<User>, session) => {
      const list = await loadWarehouses(call, req, session)
      return { ...page, content: page.content.map((u) => withWarehouses(u, list)) }
    })
  })

  // Vai trò + kho cho ô chọn và bảng phân quyền kho.
  app.get('/api/users/lookups', async (req, reply) => {
    const session = ctx.session(req, reply)
    if (!session) return reply
    const [roles, warehouses] = await Promise.all([
      call(req, session, 'GET', '/api/v1/roles'),
      loadWarehouses(call, req, session),
    ])
    if (!roles.body.success) return ctx.reply(reply, roles)
    const list = Array.isArray(roles.body.data) ? (roles.body.data as Role[]) : []
    return reply.send({
      success: true,
      data: {
        roles: list.map(({ id, code, name, allWarehouses }) => ({ id, code, name, allWarehouses })),
        warehouses: warehouses ?? [],
      },
    })
  })

  app.get('/api/users/:id', async (req, reply) => {
    const { id } = ctx.parse(idParam, req.params, reply) ?? {}
    if (id === undefined) return reply
    return relay(req, reply, 'GET', `/api/v1/users/${id}`, {}, detail(req))
  })

  app.post('/api/users', async (req, reply) => {
    const body = ctx.parse(userCreateBody, req.body, reply)
    if (!body) return reply
    return relay(req, reply, 'POST', '/api/v1/users', { body }, detail(req))
  })

  app.put('/api/users/:id', async (req, reply) => {
    const { id } = ctx.parse(idParam, req.params, reply) ?? {}
    const body = ctx.parse(userUpdateBody, req.body, reply)
    if (id === undefined || !body) return reply
    return relay(req, reply, 'PUT', `/api/v1/users/${id}`, { body }, detail(req))
  })

  app.patch('/api/users/:id/status', async (req, reply) => {
    const { id } = ctx.parse(idParam, req.params, reply) ?? {}
    const body = ctx.parse(userStatusBody, req.body, reply)
    if (id === undefined || !body) return reply
    return relay(req, reply, 'PATCH', `/api/v1/users/${id}/status`, { body }, detail(req))
  })

  app.put('/api/users/:id/warehouses', async (req, reply) => {
    const { id } = ctx.parse(idParam, req.params, reply) ?? {}
    const body = ctx.parse(assignWarehousesBody, req.body, reply)
    if (id === undefined || !body) return reply
    return relay(req, reply, 'PUT', `/api/v1/users/${id}/warehouses`, { body }, detail(req))
  })

  app.post('/api/users/:id/reset-password', async (req, reply) => {
    const { id } = ctx.parse(idParam, req.params, reply) ?? {}
    const body = ctx.parse(resetPasswordBody, req.body, reply)
    if (id === undefined || !body) return reply
    return relay(req, reply, 'POST', `/api/v1/users/${id}/reset-password`, { body })
  })
}
