import { Navigate, Outlet, useLocation } from 'react-router-dom'
import { useAuth } from './AuthProvider'

export function ProtectedRoute() {
  const { user, ready } = useAuth()
  const location = useLocation()
  if (!ready) return <main className="loading-screen">正在验证登录状态…</main>
  if (!user) return <Navigate to="/login" replace state={{ from: location }} />
  return <Outlet />
}
