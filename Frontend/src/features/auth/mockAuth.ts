import { getMockSessionUser, getMockSessionUsername, isKnownMockUser, mockSessionStorageKey } from './mockSession'
import { useAuthStore } from './authStore'

// Đăng nhập thật đi qua BFF (authStore, cookie HttpOnly). Tài khoản demo bên dưới chỉ dùng trong test (vitest,
// MODE = 'test') để thử các vai trò cho store mock; khi chạy app thì không có tác dụng.
const demoPassword = '123456'
const demoSessionEnabled = import.meta.env.MODE === 'test'

export function authenticateMockUser(username: string, password: string) {
  if (!demoSessionEnabled) return false
  const normalizedUsername = username.trim().toLocaleLowerCase()
  if (!isKnownMockUser(normalizedUsername) || password !== demoPassword) return false
  if (typeof localStorage === 'undefined') return false
  localStorage.setItem(mockSessionStorageKey, JSON.stringify({ username: normalizedUsername }))
  return true
}

export function isMockAuthenticated() {
  if (useAuthStore.getState().status === 'authed') return true
  if (!demoSessionEnabled) return false
  const username = getMockSessionUsername()
  return username !== null && isKnownMockUser(username)
}

export function clearMockSession() {
  if (typeof localStorage === 'undefined') return
  localStorage.removeItem(mockSessionStorageKey)
}

export function hasMockRole(roles: readonly string[]) {
  const user = useAuthStore.getState().user
  if (user) return roles.includes(user.role)
  if (!demoSessionEnabled) return false
  return getMockSessionUser().roles.some((role) => roles.includes(role))
}
