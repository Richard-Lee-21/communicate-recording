import { useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router-dom'
import { ApiError } from '../api/client'
import { useAuth } from './AuthProvider'

export function LoginPage() {
  const { login } = useAuth()
  const navigate = useNavigate()
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!username.trim() || !password) {
      setError('请填写用户名和密码')
      return
    }
    setPending(true)
    setError(null)
    try {
      await login(username.trim(), password)
      navigate('/projects', { replace: true })
    } catch (caught: unknown) {
      setError(caught instanceof ApiError ? caught.detail : '登录失败，请稍后重试')
    } finally {
      setPending(false)
    }
  }

  return (
    <main className="login-page">
      <section className="login-card" aria-labelledby="login-title">
        <p className="eyebrow">内部运营平台</p>
        <h1 id="login-title">沟通录音管理</h1>
        <p className="muted">请使用项目经理账号登录。</p>
        <form onSubmit={submit} noValidate>
          <label>
            用户名
            <input value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="username" />
          </label>
          <label>
            密码
            <input type="password" value={password} onChange={(event) => setPassword(event.target.value)} autoComplete="current-password" />
          </label>
          {error && <p className="alert" role="alert">{error}</p>}
          <button type="submit" disabled={pending}>{pending ? '登录中…' : '登录'}</button>
        </form>
      </section>
    </main>
  )
}
