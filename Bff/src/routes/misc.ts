import type { FastifyInstance } from 'fastify'
import type { Ctx } from '../app.js'

export function miscRoutes(app: FastifyInstance, ctx: Ctx): void {
  app.get('/api/health', async () => ({ success: true, data: { status: 'UP' } }))

  // Số cảnh báo chưa đọc cho biểu tượng chuông ở header.
  app.get('/api/notifications/unread-count', async (req, reply) => {
    const session = ctx.session(req, reply)
    if (!session) return reply
    return ctx.reply(reply, await ctx.gateway.call(session, 'GET', '/api/v1/notifications/unread-count', { ip: req.ip }))
  })
}
