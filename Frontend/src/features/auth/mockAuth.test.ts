import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authenticateMockUser, clearMockSession, hasMockRole, isMockAuthenticated } from './mockAuth'
import { useAuthStore } from './authStore'
import { getMockSessionUser } from './mockSession'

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

  it('loads the selected demo account roles from the active session', () => {
    expect(authenticateMockUser('admin', 'wrong')).toBe(false)
    expect(isMockAuthenticated()).toBe(false)
    expect(authenticateMockUser('storekeeper', '123456')).toBe(true)
    expect(isMockAuthenticated()).toBe(true)
    expect(hasMockRole(['STOREKEEPER'])).toBe(true)
    expect(hasMockRole(['MANAGER'])).toBe(false)
    clearMockSession()
    expect(authenticateMockUser('manager', '123456')).toBe(true)
    expect(hasMockRole(['MANAGER'])).toBe(true)
    expect(hasMockRole(['ADMIN'])).toBe(false)
    clearMockSession()
    expect(isMockAuthenticated()).toBe(false)
  })
})

describe('phiên đăng nhập thật qua BFF', () => {
  afterEach(() => {
    useAuthStore.setState({ user: null, status: 'loading' })
  })

  it('vai trò và trạng thái đăng nhập lấy từ phiên BFF', () => {
    expect(isMockAuthenticated()).toBe(false)
    useAuthStore.setState({
      status: 'authed',
      user: {
        id: 9, username: 'quanly', email: 'ql@example.com', fullName: 'Quản lý', role: 'MANAGER', roleName: 'Quản lý',
        allWarehouses: false, defaultWarehouseId: 1, defaultWarehouse: { id: 1, code: 'HN01', name: 'Kho HN' },
      },
    })
    expect(isMockAuthenticated()).toBe(true)
    expect(hasMockRole(['MANAGER'])).toBe(true)
    expect(hasMockRole(['ADMIN'])).toBe(false)
    expect(getMockSessionUser()).toMatchObject({ username: 'quanly', roles: ['MANAGER'] })
  })
})
