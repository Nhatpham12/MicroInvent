import axios from 'axios'

export const authStorageKey = 'microinvent.auth'

type AuthSession = {
  accessToken: string
  refreshToken: string
  user: {
    id: number
    username: string
    fullName: string
    role: string
  }
}

export function getAuthSession(): AuthSession | null {
  if (typeof localStorage === 'undefined') return null
  const raw = localStorage.getItem(authStorageKey)
  if (!raw) return null
  try {
    return JSON.parse(raw) as AuthSession
  } catch {
    localStorage.removeItem(authStorageKey)
    return null
  }
}

export function setAuthSession(session: AuthSession) {
  if (typeof localStorage === 'undefined') return
  localStorage.setItem(authStorageKey, JSON.stringify(session))
}

export function clearAuthSession() {
  if (typeof localStorage === 'undefined') return
  localStorage.removeItem(authStorageKey)
}

export const apiClient = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080',
  headers: {
    'X-Tenant-Id': import.meta.env.VITE_TENANT_ID ?? 'tigernet',
  },
})

apiClient.interceptors.request.use((config) => {
  const session = getAuthSession()
  if (session?.accessToken) {
    config.headers.Authorization = `Bearer ${session.accessToken}`
  }
  return config
})

apiClient.interceptors.response.use(
  (response) => response,
  async (error) => {
    const status = error.response?.status
    const originalRequest = error.config as (typeof error.config & { _retry?: boolean })
    const session = getAuthSession()
    if (status !== 401 || !session?.refreshToken || originalRequest?._retry) {
      return Promise.reject(error)
    }
    originalRequest._retry = true
    try {
      const baseUrl = import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080'
      const response = await axios.post(`${baseUrl}/api/v1/auth/refresh`, {
        refreshToken: session.refreshToken,
      }, {
        headers: {
          'X-Tenant-Id': import.meta.env.VITE_TENANT_ID ?? 'tigernet',
        },
      })
      const tokenData = response.data.data
      setAuthSession({
        accessToken: tokenData.accessToken,
        refreshToken: tokenData.refreshToken,
        user: {
          id: tokenData.user.id,
          username: tokenData.user.username,
          fullName: tokenData.user.fullName,
          role: tokenData.user.role,
        },
      })
      originalRequest.headers = originalRequest.headers ?? {}
      originalRequest.headers.Authorization = `Bearer ${tokenData.accessToken}`
      return apiClient(originalRequest)
    } catch {
      clearAuthSession()
      return Promise.reject(error)
    }
  },
)
