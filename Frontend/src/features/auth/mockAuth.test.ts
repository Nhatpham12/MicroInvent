import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authenticateMockUser, clearMockSession, hasMockRole, isMockAuthenticated } from './mockAuth'

describe('mock frontend session', () => {
  const values = new Map<string, string>()

  beforeEach(() => {
    values.clear()
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => values.get(key) ?? null,
      setItem: (key: string, value: string) => values.set(key, value),
      removeItem: (key: string) => values.delete(key),
    })
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('only establishes the documented demo session for the demo credentials', () => {
    expect(authenticateMockUser('admin', 'wrong')).toBe(false)
    expect(isMockAuthenticated()).toBe(false)
    expect(authenticateMockUser('admin', '123456')).toBe(true)
    expect(isMockAuthenticated()).toBe(true)
    expect(hasMockRole(['ADMIN'])).toBe(true)
    clearMockSession()
    expect(isMockAuthenticated()).toBe(false)
  })
})
