import { Navigate, Route, Routes } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider'
import { LoginPage } from '../auth/LoginPage'
import { ProtectedRoute } from '../auth/ProtectedRoute'
import { AppShell } from '../layout/AppShell'

function ProjectsPlaceholder() {
  return <AppShell><section><h2>项目总览</h2><p className="muted">项目管理功能将在下一批次接入。</p></section></AppShell>
}

export function App() {
  const { bootstrapState, bootstrapError, retryBootstrap } = useAuth()
  if (bootstrapState === 'loading') return <main className="loading-screen">正在验证登录状态…</main>
  if (bootstrapState === 'error') return <main className="loading-screen"><section><p className="alert" role="alert">{bootstrapError}</p><button type="button" onClick={retryBootstrap}>重试</button></section></main>
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route element={<ProtectedRoute />}><Route path="/projects" element={<ProjectsPlaceholder />} /></Route>
      <Route path="*" element={<Navigate to="/projects" replace />} />
    </Routes>
  )
}
