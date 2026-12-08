import { getMockSessionUser, getMockSessionUsername, isKnownMockUser, mockSessionStorageKey } from './mockSession'

const demoPassword = '123456'

export function authenticateMockUser(username: string, password: string) {
  const normalizedUsername = username.trim().toLocaleLowerCase()
  if (!isKnownMockUser(normalizedUsername) || password !== demoPassword) return false
  localStorage.setItem(mockSessionStorageKey, JSON.stringify({ username: normalizedUsername }))
  return true
}

export function isMockAuthenticated() {
  const username = getMockSessionUsername()
  return username !== null && isKnownMockUser(username)
}

export function clearMockSession() {
  localStorage.removeItem(mockSessionStorageKey)
}

export function hasMockRole(roles: readonly string[]) {
  return getMockSessionUser().roles.some((role) => roles.includes(role))
}
