import { getMockSessionUser, getMockSessionUsername, isKnownMockUser, mockSessionStorageKey } from './mockSession'
import { clearAuthSession, getAuthSession } from '../../services/apiClient'

const demoPassword = '123456'

export function authenticateMockUser(username: string, password: string) {
  const normalizedUsername = username.trim().toLocaleLowerCase()
  if (!isKnownMockUser(normalizedUsername) || password !== demoPassword) return false
  if (typeof localStorage === 'undefined') return false
  localStorage.setItem(mockSessionStorageKey, JSON.stringify({ username: normalizedUsername }))
  return true
}

export function isMockAuthenticated() {
  if (getAuthSession()?.accessToken) return true
  const username = getMockSessionUsername()
  return username !== null && isKnownMockUser(username)
}

export function clearMockSession() {
  if (typeof localStorage === 'undefined') return
  localStorage.removeItem(mockSessionStorageKey)
  clearAuthSession()
}

export function hasMockRole(roles: readonly string[]) {
  const realSession = getAuthSession()
  if (realSession) return roles.includes(realSession.user.role)
  return getMockSessionUser().roles.some((role) => roles.includes(role))
}
