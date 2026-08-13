import { QueryClientProvider } from '@tanstack/react-query'
import { Navigate, Route, Routes } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider'
import { queryClient } from './queryClient'
import { LoginPage } from '../auth/LoginPage'
import { ProtectedRoute } from '../auth/ProtectedRoute'
import { ProjectOverviewPage } from '../projects/ProjectOverviewPage'
import { ProjectWorkspacePage } from '../projects/ProjectWorkspacePage'

export function App() {
  const { bootstrapState, bootstrapError, retryBootstrap } = useAuth()
  if (bootstrapState === 'loading') return <main className="loading-screen">正在验证登录状态…</main>
  if (bootstrapState === 'error') return <main className="loading-screen"><section><p className="alert" role="alert">{bootstrapError}</p><button type="button" onClick={retryBootstrap}>重试</button></section></main>
  return <QueryClientProvider client={queryClient}><Routes>
    <Route path="/login" element={<LoginPage />} />
    <Route element={<ProtectedRoute />}><Route path="/projects" element={<ProjectOverviewPage />} /><Route path="/projects/:projectId" element={<ProjectWorkspacePage />} /></Route>
    <Route path="*" element={<Navigate to="/projects" replace />} />
  </Routes></QueryClientProvider>
}
