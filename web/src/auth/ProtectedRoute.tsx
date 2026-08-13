import { Navigate, Outlet, useLocation } from 'react-router-dom'
import { useAuth } from './AuthProvider'

export function ProtectedRoute() {
  const { user, bootstrapState, bootstrapError, retryBootstrap } = useAuth()
  const location = useLocation()
  if (bootstrapState === 'loading') return <main className="loading-screen">正在验证登录状态…</main>
  if (bootstrapState === 'error') return <main className="loading-screen"><section><p className="alert" role="alert">{bootstrapError}</p><button type="button" onClick={retryBootstrap}>重试</button></section></main>
  if (!user) return <Navigate to="/login" replace state={{ from: location }} />
  return <Outlet />
}
