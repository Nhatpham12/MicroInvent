import { create } from 'zustand'
import * as authApi from '../../api/auth'
import type { Me } from '../../api/auth'
import { setUnauthorizedHandler } from '../../api/http'

type AuthStatus = 'loading' | 'authed' | 'anon'

type AuthStore = {
  user: Me | null
  status: AuthStatus
  /** Hỏi BFF xem cookie phiên còn dùng được không (gọi một lần khi mở app). */
  bootstrap: () => Promise<void>
  login: (username: string, password: string) => Promise<void>
  logout: () => Promise<void>
}

export const useAuthStore = create<AuthStore>((set) => ({
  user: null,
  status: 'loading',
  async bootstrap() {
    try {
      set({ user: await authApi.fetchMe(), status: 'authed' })
    } catch {
      set({ user: null, status: 'anon' })
    }
  },
  async login(username, password) {
    set({ user: await authApi.login(username, password), status: 'authed' })
  },
  async logout() {
    try {
      await authApi.logout()
    } finally {
      set({ user: null, status: 'anon' })
    }
  },
}))

// Mọi request bị BFF trả 401 (phiên hết hạn / bị thu hồi) đều đưa người dùng về màn đăng nhập.
setUnauthorizedHandler(() => useAuthStore.setState({ user: null, status: 'anon' }))
