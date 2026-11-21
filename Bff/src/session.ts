import { randomBytes } from 'node:crypto'

/** Phiên đăng nhập ở phía BFF: token không bao giờ gửi xuống trình duyệt, cookie chỉ chứa id ngẫu nhiên. */
export type Session = {
  id: string
  accessToken: string
  accessExpiresAt: number
  refreshToken: string
  lastSeen: number
  /** Lần refresh đang chạy (dùng chung để chỉ refresh một lần khi nhiều request cùng gặp 401). */
  refreshing?: Promise<boolean>
}

export type Tokens = { accessToken: string; refreshToken: string; expiresInSeconds: number }

export class SessionStore {
  private readonly sessions = new Map<string, Session>()

  constructor(
    private readonly idleMs: number,
    private readonly now: () => number = Date.now,
  ) {}

  create(tokens: Tokens): Session {
    const session: Session = {
      id: randomBytes(32).toString('base64url'),
      accessToken: tokens.accessToken,
      accessExpiresAt: this.now() + tokens.expiresInSeconds * 1000,
      refreshToken: tokens.refreshToken,
      lastSeen: this.now(),
    }
    this.sessions.set(session.id, session)
    return session
  }

  /** Trả phiên còn hạn (và gia hạn thời gian nhàn rỗi); phiên quá hạn bị xóa. */
  get(id: string | undefined): Session | undefined {
    if (!id) return undefined
    const session = this.sessions.get(id)
    if (!session) return undefined
    if (this.now() - session.lastSeen > this.idleMs) {
      this.sessions.delete(id)
      return undefined
    }
    session.lastSeen = this.now()
    return session
  }

  setTokens(session: Session, tokens: Tokens): void {
    session.accessToken = tokens.accessToken
    session.refreshToken = tokens.refreshToken
    session.accessExpiresAt = this.now() + tokens.expiresInSeconds * 1000
  }

  delete(id: string): void {
    this.sessions.delete(id)
  }

  sweep(): void {
    for (const [id, session] of this.sessions) {
      if (this.now() - session.lastSeen > this.idleMs) this.sessions.delete(id)
    }
  }

  get size(): number {
    return this.sessions.size
  }
}
