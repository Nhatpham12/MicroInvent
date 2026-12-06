import { mockSessionUser } from './mockSession'

const sessionStorageKey = 'microinvent.mock-session'
const demoUsername = 'admin'
const demoPassword = '123456'

export function authenticateMockUser(username: string, password: string) {
  if (username.trim() !== demoUsername || password !== demoPassword) return false
  localStorage.setItem(sessionStorageKey, demoUsername)
  return true
}

export function isMockAuthenticated() {
  return localStorage.getItem(sessionStorageKey) === demoUsername
}

export function clearMockSession() {
  localStorage.removeItem(sessionStorageKey)
}

export function hasMockRole(roles: readonly string[]) {
  return roles.some((role) => mockSessionUser.roles.includes(role))
}
