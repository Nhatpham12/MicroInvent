import { getAuthSession } from '../../services/apiClient'

export type MockRole = 'ADMIN' | 'MANAGER' | 'STOREKEEPER' | 'SALES' | 'ACCOUNTANT'

export type MockUser = {
  id: number
  username: string
  fullName: string
  displayName: string
  roles: MockRole[]
}

export const mockSessionStorageKey = 'microinvent.mock-session'

const demoUsers: MockUser[] = [
  { id: 1, username: 'admin', fullName: 'Nguyễn Văn An', displayName: 'Nguyễn An', roles: ['ADMIN'] },
  { id: 2, username: 'manager', fullName: 'Trần Thị Bình', displayName: 'Trần Bình', roles: ['MANAGER'] },
  { id: 3, username: 'storekeeper', fullName: 'Lê Quốc Cường', displayName: 'Lê Cường', roles: ['STOREKEEPER'] },
  { id: 4, username: 'sales', fullName: 'Đỗ Thanh Mai', displayName: 'Đỗ Mai', roles: ['SALES'] },
  { id: 5, username: 'accountant', fullName: 'Phạm Minh Châu', displayName: 'Phạm Châu', roles: ['ACCOUNTANT'] },
  { id: 6, username: 'manager2', fullName: 'Nguyễn Minh Đức', displayName: 'Nguyễn Đức', roles: ['MANAGER'] },
]

function storedUsername() {
  if (typeof localStorage === 'undefined') return null
  const stored = localStorage.getItem(mockSessionStorageKey)
  if (!stored) return null
  try {
    const parsed: unknown = JSON.parse(stored)
    if (typeof parsed === 'string') return parsed
    if (parsed && typeof parsed === 'object' && 'username' in parsed && typeof parsed.username === 'string') {
      return parsed.username
    }
  } catch {
    return stored
  }
  return null
}

export function getMockSessionUser(): MockUser {
  const authSession = getAuthSession()
  if (authSession) {
    const role = authSession.user.role as MockRole
    return {
      id: authSession.user.id,
      username: authSession.user.username,
      fullName: authSession.user.fullName,
      displayName: authSession.user.fullName,
      roles: [role],
    }
  }
  const username = storedUsername()
  return demoUsers.find((user) => user.username === username) ?? demoUsers[0]
}

export function getMockSessionUsername() {
  return storedUsername()
}

export function isKnownMockUser(username: string) {
  return demoUsers.some((user) => user.username === username)
}

export const mockSessionUser = {
  get id() { return getMockSessionUser().id },
  get username() { return getMockSessionUser().username },
  get fullName() { return getMockSessionUser().fullName },
  get displayName() { return getMockSessionUser().displayName },
  get roles() { return getMockSessionUser().roles },
}
