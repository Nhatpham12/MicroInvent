import axios from 'axios'
import { apiClient, clearAuthSession, setAuthSession } from './apiClient'

export type ApiUser = {
  id: number
  username: string
  email: string
  fullName: string
  phone: string | null
  role: string
  roleName: string
  permissions: string[]
  allWarehouses: boolean
  warehouses: unknown[]
  defaultWarehouseId: number | null
  lastLoginAt: string | null
}

export type LoginResponse = {
  accessToken: string
  refreshToken: string
  tokenType: string
  expiresIn: number
  user: ApiUser
}

type ApiEnvelope<T> = {
  success: boolean
  data: T
  error?: {
    code?: string
    message?: string
  }
}

export async function login(username: string, password: string) {
  const response = await apiClient.post<ApiEnvelope<LoginResponse>>('/api/v1/auth/login', {
    username,
    password,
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
  return tokenData
}

export async function logout() {
  const session = JSON.parse(localStorage.getItem('microinvent.auth') ?? 'null') as
    | { refreshToken?: string }
    | null
  if (session?.refreshToken) {
    try {
      await apiClient.post('/api/v1/auth/logout', { refreshToken: session.refreshToken })
    } catch {
      // Local logout is still required when the server is unavailable.
    }
  }
  clearAuthSession()
}

export async function forgotPassword(email: string) {
  await apiClient.post('/api/v1/auth/forgot-password', { email })
}

export async function verifyOtp(email: string, otp: string) {
  const response = await apiClient.post<ApiEnvelope<{ resetToken: string; expiresIn: number }>>(
    '/api/v1/auth/verify-otp',
    { email, otp },
  )
  return response.data.data
}

export async function resetPassword(resetToken: string, newPassword: string) {
  await apiClient.post('/api/v1/auth/reset-password', { resetToken, newPassword })
}

export function getApiErrorMessage(error: unknown) {
  if (axios.isAxiosError(error)) {
    const envelope = error.response?.data as ApiEnvelope<unknown> | undefined
    return envelope?.error?.message ?? 'Không thể kết nối máy chủ.'
  }
  return 'Không thể kết nối máy chủ.'
}
