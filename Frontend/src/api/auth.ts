import { request } from './http'

export type Me = {
  id: number
  username: string
  email: string
  fullName: string
  role: string
  roleName: string
  allWarehouses: boolean
  defaultWarehouseId: number | null
  /** BFF ghép thêm từ inventory-service; null khi chưa có kho mặc định hoặc không tra được. */
  defaultWarehouse: { id: number; code: string; name: string } | null
}

// Đăng nhập / phiên: các request này không tự chuyển về /login khi 401 (401 ở đây là kết quả bình thường).
export async function login(username: string, password: string) {
  const { data } = await request<{ user: Me }>({ method: 'POST', url: '/auth/login', data: { username, password } }, { silent401: true })
  return data.user
}

export const logout = () => request({ method: 'POST', url: '/auth/logout' }, { silent401: true })

export async function fetchMe() {
  const { data } = await request<Me>({ method: 'GET', url: '/auth/me' }, { silent401: true })
  return data
}

export const forgotPassword = (email: string) =>
  request({ method: 'POST', url: '/auth/forgot-password', data: { email } }, { silent401: true })

export async function verifyOtp(email: string, otp: string) {
  const { data } = await request<{ resetToken: string }>(
    { method: 'POST', url: '/auth/verify-otp', data: { email, otp } },
    { silent401: true },
  )
  return data.resetToken
}

export const resetPassword = (resetToken: string, newPassword: string) =>
  request({ method: 'POST', url: '/auth/reset-password', data: { resetToken, newPassword } }, { silent401: true })

export async function fetchUnreadCount() {
  const { data } = await request<{ count: number }>({ method: 'GET', url: '/notifications/unread-count' })
  return data.count
}
