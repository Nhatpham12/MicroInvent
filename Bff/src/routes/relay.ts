import type { FastifyReply, FastifyRequest } from 'fastify'
import type { Ctx } from '../app.js'
import type { CallOptions } from '../gateway.js'
import type { Session } from '../session.js'

/** Hai tiện ích chung cho các route cần đăng nhập. */
export function makeRelay(ctx: Ctx) {
  // Gọi gateway bằng token của phiên, kèm IP thật và các header được phép chuyển tiếp.
  const call = (req: FastifyRequest, session: Session, method: string, path: string, extra: CallOptions = {}) =>
    ctx.gateway.call(session, method, path, { ip: req.ip, headers: ctx.forward(req), ...extra })

  // Gọi backend rồi (nếu thành công) đổi data bằng `map` (có thể async). Lỗi được chuyển nguyên khuôn cho client.
  const relay = async (
    req: FastifyRequest,
    reply: FastifyReply,
    method: string,
    path: string,
    extra: CallOptions = {},
    map: (data: any, session: Session) => unknown = (data) => data,
  ) => {
    const session = ctx.session(req, reply)
    if (!session) return reply
    const result = await call(req, session, method, path, extra)
    if (!result.body.success) return ctx.reply(reply, result)
    return ctx.reply(reply, { ...result, body: { ...result.body, data: await map(result.body.data, session) } })
  }

  return { call, relay }
}
