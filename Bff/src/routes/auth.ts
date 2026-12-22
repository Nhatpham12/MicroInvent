import type { FastifyInstance } from 'fastify'
import type { Ctx } from '../app.js'
import { readTokens } from '../gateway.js'
import { forgotBody, loginBody, resetBody, verifyOtpBody } from '../schemas.js'
import type { Session } from '../session.js'
import { SESSION_COOKIE, cookieOptions } from '../sessionCookie.js'

type User = { defaultWarehouseId?: number | null } & Record<string, unknown>

export function authRoutes(app: FastifyInstance, ctx: Ctx): void {
  const { gateway, sessions, config } = ctx

  // Thêm tên kho mặc định vào thông tin người dùng (me chỉ có id kho). Lỗi inventory-service thì để null, không chặn đăng nhập.
  async function withDefaultWarehouse(ip: string, session: Session, user: User | undefined) {
    if (!user) return user
    let defaultWarehouse: { id: number; code: string; name: string } | null = null
    if (user.defaultWarehouseId != null) {
      const list = await gateway.call(session, 'GET', '/api/v1/warehouses', { ip, query: { size: 100 } })
      const found = (list.body.data as { content?: { id: number; code: string; name: string }[] } | undefined)?.content?.find(
        (w) => w.id === user.defaultWarehouseId,
      )
      if (found) defaultWarehouse = { id: found.id, code: found.code, name: found.name }
    }
    return { ...user, defaultWarehouse }
  }

  // Đăng nhập: token ở lại BFF, trình duyệt chỉ nhận cookie phiên + thông tin người dùng.
  app.post('/api/auth/login', async (req, reply) => {
    const body = ctx.parse(loginBody, req.body, reply)
    if (!body) return reply
    const result = await gateway.publicCall('POST', '/api/v1/auth/login', { body, ip: req.ip })
    const tokens = readTokens(result)
    if (!tokens) return ctx.reply(reply, result)

    // Đăng nhập lại: bỏ phiên cũ (nếu có) để mỗi lần login luôn có id mới.
    const previous = req.cookies[SESSION_COOKIE]
    if (previous) sessions.delete(previous)
    const session = sessions.create(tokens)
    const user = await withDefaultWarehouse(req.ip, session, (result.body.data as { user?: User }).user)
    reply.setCookie(SESSION_COOKIE, session.id, { ...cookieOptions(config), maxAge: Math.floor(config.sessionIdleMs / 1000) })
    return reply.send({ success: true, data: { user } })
  })

  app.post('/api/auth/logout', async (req, reply) => {
    const session = sessions.get(req.cookies[SESSION_COOKIE])
    if (session) {
      // Thu hồi refresh token ở backend (best effort). Refresh trước nếu cần để không gửi token đã bị xoay vòng.
      if (await gateway.ensureFresh(session)) {
        await gateway.call(session, 'POST', '/api/v1/auth/logout', { body: { refreshToken: session.refreshToken }, ip: req.ip })
      }
      sessions.delete(session.id)
    }
    reply.clearCookie(SESSION_COOKIE, cookieOptions(config))
    return reply.send({ success: true })
  })

  app.get('/api/auth/me', async (req, reply) => {
    const session = ctx.session(req, reply)
    if (!session) return reply
    const me = await gateway.call(session, 'GET', '/api/v1/auth/me', { ip: req.ip })
    if (!me.body.success) return ctx.reply(reply, me)
    return ctx.reply(reply, { ...me, body: { ...me.body, data: await withDefaultWarehouse(req.ip, session, me.body.data as User) } })
  })

  // Quên mật khẩu: chuyển tiếp kèm IP client để gateway giới hạn 10 lần/phút theo từng IP.
  const publicPost = (path: string, upstream: string, schema: Parameters<typeof ctx.parse>[0]) =>
    app.post(path, async (req, reply) => {
      const body = ctx.parse(schema, req.body, reply)
      if (!body) return reply
      return ctx.reply(reply, await gateway.publicCall('POST', upstream, { body, ip: req.ip }))
    })
  publicPost('/api/auth/forgot-password', '/api/v1/auth/forgot-password', forgotBody)
  publicPost('/api/auth/verify-otp', '/api/v1/auth/verify-otp', verifyOtpBody)
  publicPost('/api/auth/reset-password', '/api/v1/auth/reset-password', resetBody)
}
