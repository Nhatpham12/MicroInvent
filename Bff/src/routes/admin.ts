import type { FastifyInstance } from 'fastify'
import type { Ctx } from '../app.js'
import { auditLogQuery, backupQuery, longIdParam } from '../schemas.js'
import { makeRelay } from './relay.js'

/**
 * Màn admin phụ (T49): nhật ký thao tác (#73) và backup (#71–72) của report-service.
 * Quyền (ADMIN / MANAGER cho nhật ký, ADMIN cho backup) do backend kiểm; BFF chỉ lọc tham số và gắn token phiên.
 */
export function adminRoutes(app: FastifyInstance, ctx: Ctx): void {
  const { relay } = makeRelay(ctx)

  app.get('/api/audit-logs', async (req, reply) => {
    const q = ctx.parse(auditLogQuery, req.query, reply)
    if (!q) return reply
    return relay(req, reply, 'GET', '/api/v1/audit-logs', { query: q })
  })

  app.get('/api/audit-logs/:id', async (req, reply) => {
    const { id } = ctx.parse(longIdParam, req.params, reply) ?? {}
    if (id === undefined) return reply
    return relay(req, reply, 'GET', `/api/v1/audit-logs/${id}`)
  })

  app.get('/api/admin/backups', async (req, reply) => {
    const q = ctx.parse(backupQuery, req.query, reply)
    if (!q) return reply
    return relay(req, reply, 'GET', '/api/v1/admin/backups', { query: q })
  })

  // 202 + bản ghi RUNNING; đang có bản khác chạy thì backend trả 409, BFF chuyển nguyên.
  app.post('/api/admin/backups', async (req, reply) => relay(req, reply, 'POST', '/api/v1/admin/backups'))
}
