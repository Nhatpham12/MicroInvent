import { useEffect } from 'react'
import type { ReactNode } from 'react'
import { Navigate } from 'react-router-dom'
import { useAuthStore } from './authStore'

/** Chặn các màn cần đăng nhập; mở app lần đầu thì hỏi BFF trạng thái phiên trước. */
export function RequireAuth({ children }: { children: ReactNode }) {
  const status = useAuthStore((state) => state.status)
  const bootstrap = useAuthStore((state) => state.bootstrap)

  useEffect(() => {
    if (status === 'loading') void bootstrap()
  }, [status, bootstrap])

  if (status === 'loading') return <p className="session-loading" role="status">Đang kiểm tra phiên đăng nhập…</p>
  if (status === 'anon') return <Navigate to="/login" replace />
  return <>{children}</>
}

/** Màn đăng nhập / quên mật khẩu: đã đăng nhập rồi thì vào thẳng danh mục. */
export function RedirectIfAuthed({ children }: { children: ReactNode }) {
  const status = useAuthStore((state) => state.status)
  const bootstrap = useAuthStore((state) => state.bootstrap)

  useEffect(() => {
    if (status === 'loading') void bootstrap()
  }, [status, bootstrap])

  if (status === 'authed') return <Navigate to="/catalog/products" replace />
  return <>{children}</>
}
