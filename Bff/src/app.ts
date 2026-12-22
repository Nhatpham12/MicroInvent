import cookie from '@fastify/cookie'
import Fastify from 'fastify'
import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify'
import type { ZodType } from 'zod'
import type { Config } from './config.js'
import { fail, unauthorized } from './envelope.js'
import type { UpstreamResult } from './envelope.js'
import { Gateway } from './gateway.js'
import { adminRoutes } from './routes/admin.js'
import { authRoutes } from './routes/auth.js'
import { catalogRoutes } from './routes/catalog.js'
import { miscRoutes } from './routes/misc.js'
import { receiptRoutes } from './routes/receipts.js'
import { userRoutes } from './routes/users.js'
import { SessionStore } from './session.js'
import type { Session } from './session.js'
import { SESSION_COOKIE, cookieOptions } from './sessionCookie.js'

export type Deps = { config: Config; sessions: SessionStore; gateway: Gateway }

/** Tiện ích dùng chung cho các route. */
export type Ctx = Deps & {
  reply: (reply: FastifyReply, result: UpstreamResult) => FastifyReply
  /** Phiên của request, hoặc trả 401 và undefined. */
  session: (req: FastifyRequest, reply: FastifyReply) => Session | undefined
  /** Kiểm kiểu dữ liệu bằng zod; sai thì trả 400 theo khuôn lỗi của backend và undefined. */
  parse: <T>(schema: ZodType<T>, value: unknown, reply: FastifyReply) => T | undefined
  /** Header cho phép chuyển tiếp xuống gateway. */
  forward: (req: FastifyRequest) => Record<string, string>
}

const UNSAFE = new Set(['POST', 'PUT', 'PATCH', 'DELETE'])

export function buildApp(config: Config, overrides: Partial<Deps> = {}): FastifyInstance {
  const sessions = overrides.sessions ?? new SessionStore(config.sessionIdleMs)
  const gateway = overrides.gateway ?? new Gateway(config, sessions)

  const app = Fastify({
    trustProxy: config.trustProxy,
    bodyLimit: 1_048_576,
    logger: {
      level: config.logLevel,
      // Không ghi query string (từ khóa tìm kiếm có thể là tên/SĐT khách hàng) và không ghi body.
      serializers: {
        req: (req: FastifyRequest) => ({ method: req.method, url: req.url.split('?')[0], remoteAddress: req.ip }),
      },
      // Không bao giờ ghi token / cookie vào log.
      redact: ['req.headers.authorization', 'req.headers.cookie', 'res.headers["set-cookie"]'],
    },
  })

  app.register(cookie)

  // Dọn phiên quá hạn mỗi phút để bộ nhớ không phình ra.
  const sweeper = setInterval(() => sessions.sweep(), 60_000)
  sweeper.unref()
  app.addHook('onClose', async () => clearInterval(sweeper))

  // CSRF: cookie phiên là SameSite=Strict; thêm hai lớp nữa cho request ghi dữ liệu:
  // phải có header tự đặt (trình duyệt không cho form/site khác tự gắn) và Origin (nếu có) phải nằm trong danh sách.
  app.addHook('onRequest', async (req, reply) => {
    reply.header('Cache-Control', 'no-store')
    if (!UNSAFE.has(req.method)) return
    const origin = req.headers.origin
    if (!req.headers['x-requested-with'] || (origin && !config.allowedOrigins.includes(origin))) {
      return reply.code(403).send(fail(403, 'FORBIDDEN', 'Yêu cầu bị từ chối').body)
    }
  })

  const ctx: Ctx = {
    config,
    sessions,
    gateway,
    reply(reply, result) {
      if (result.retryAfter) reply.header('Retry-After', result.retryAfter)
      return reply.code(result.status).send(result.body)
    },
    session(req, reply) {
      const session = sessions.get(req.cookies[SESSION_COOKIE])
      if (!session) {
        reply.clearCookie(SESSION_COOKIE, cookieOptions(config))
        ctx.reply(reply, unauthorized())
        return undefined
      }
      // Phiên trượt theo thời gian nhàn rỗi ở server: gia hạn cả cookie để hai bên hết hạn cùng lúc.
      reply.setCookie(SESSION_COOKIE, session.id, { ...cookieOptions(config), maxAge: Math.floor(config.sessionIdleMs / 1000) })
      return session
    },
    parse(schema, value, reply) {
      const parsed = schema.safeParse(value ?? {})
      if (parsed.success) return parsed.data
      const fields: Record<string, string> = {}
      for (const issue of parsed.error.issues) fields[issue.path.join('.') || '_'] = 'Giá trị không hợp lệ'
      ctx.reply(reply, fail(400, 'VALIDATION_ERROR', 'Dữ liệu không hợp lệ', fields))
      return undefined
    },
    forward(req) {
      const headers: Record<string, string> = {}
      const warehouse = req.headers['x-warehouse-id']
      if (typeof warehouse === 'string' && /^\d{1,10}$/.test(warehouse)) headers['X-Warehouse-Id'] = warehouse
      const key = req.headers['idempotency-key']
      if (typeof key === 'string' && /^[\w\-:.]{1,100}$/.test(key)) headers['Idempotency-Key'] = key
      return headers
    },
  }

  app.setErrorHandler((error: { statusCode?: number }, req, reply) => {
    const status = error.statusCode && error.statusCode >= 400 && error.statusCode < 500 ? error.statusCode : 500
    if (status === 500) req.log.error({ err: error }, 'lỗi không xử lý được')
    // Không trả thông điệp/stack của lỗi nội bộ cho client.
    const result =
      status === 500 ? fail(500, 'INTERNAL_ERROR', 'Lỗi hệ thống') : fail(status, 'BAD_REQUEST', 'Yêu cầu không hợp lệ')
    return reply.code(status).send(result.body)
  })
  app.setNotFoundHandler((_req, reply) => reply.code(404).send(fail(404, 'NOT_FOUND', 'Không tìm thấy dữ liệu').body))

  miscRoutes(app, ctx)
  authRoutes(app, ctx)
  catalogRoutes(app, ctx)
  receiptRoutes(app, ctx)
  userRoutes(app, ctx)
  adminRoutes(app, ctx)
  return app
}

