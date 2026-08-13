import { type ReactNode } from 'react'
import { useNavigate } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider'

export function AppShell({ children }: { children: ReactNode }) {
  const { user, logout } = useAuth()
  const navigate = useNavigate()
  async function handleLogout() {
    await logout()
    navigate('/login', { replace: true })
  }
  return (
    <div className="app-shell">
      <header className="app-header">
        <div><p className="eyebrow">内部运营平台</p><h1>沟通录音管理</h1></div>
        <div className="user-controls">
          <span>{user?.username} · {user?.role}</span>
          <button type="button" className="secondary" onClick={handleLogout}>退出登录</button>
        </div>
      </header>
      <main className="app-content">{children}</main>
    </div>
  )
}
