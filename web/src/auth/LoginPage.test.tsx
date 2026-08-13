import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import { App } from '../app/App'
import { AuthProvider } from './AuthProvider'
import { LoginPage } from './LoginPage'

function CurrentPath() { return <p data-testid="location">{useLocation().pathname}</p> }
function session(username = 'manager.test') { return new Response(JSON.stringify({ user: { id: 'user-1', username, role: 'PROJECT_MANAGER' }, csrf_token: 'csrf' })) }
function anonymous() { return new Response(JSON.stringify({ detail: 'Not authenticated' }), { status: 401 }) }
function renderLogin() {
  return render(<QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={['/login']}><AuthProvider><Routes><Route path="/login" element={<LoginPage />} /><Route path="/projects" element={<CurrentPath />} /></Routes></AuthProvider></MemoryRouter></QueryClientProvider>)
}
function renderApp(entries: string[]) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(<QueryClientProvider client={client}><MemoryRouter initialEntries={entries}><AuthProvider><App /></AuthProvider></MemoryRouter></QueryClientProvider>)
}

describe('LoginPage', () => {
  it('redirects to projects after a successful login', async () => {
    const user = userEvent.setup()
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(anonymous()).mockResolvedValueOnce(session()))
    renderLogin()
    await user.type(await screen.findByLabelText('用户名'), 'manager.test')
    await user.type(screen.getByLabelText('密码'), 'correct-password')
    await user.click(screen.getByRole('button', { name: '登录' }))
    expect(await screen.findByTestId('location')).toHaveTextContent('/projects')
    expect((vi.mocked(fetch).mock.calls[1]![1]!.headers as Headers).get('X-CSRF-Token')).toBeNull()
  })

  it('keeps an invalid-login error visible', async () => {
    const user = userEvent.setup()
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(anonymous()).mockResolvedValueOnce(new Response(JSON.stringify({ detail: '用户名或密码错误' }), { status: 401 })))
    renderLogin()
    await user.type(await screen.findByLabelText('用户名'), 'manager.test')
    await user.type(screen.getByLabelText('密码'), 'wrong-password')
    await user.click(screen.getByRole('button', { name: '登录' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('用户名或密码错误')
  })

  it('validates blank credentials without issuing a request', async () => {
    const user = userEvent.setup()
    const fetchMock = vi.fn().mockResolvedValue(anonymous())
    vi.stubGlobal('fetch', fetchMock)
    renderLogin()
    await screen.findByLabelText('用户名')
    await user.click(screen.getByRole('button', { name: '登录' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('请填写用户名和密码')
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('submits a pending login only once', async () => {
    const user = userEvent.setup()
    let resolveLogin!: (value: Response) => void
    const pendingLogin = new Promise<Response>((resolve) => { resolveLogin = resolve })
    const fetchMock = vi.fn().mockResolvedValueOnce(anonymous()).mockReturnValueOnce(pendingLogin)
    vi.stubGlobal('fetch', fetchMock)
    renderLogin()
    await user.type(await screen.findByLabelText('用户名'), 'manager.test')
    await user.type(screen.getByLabelText('密码'), 'password')
    const submit = screen.getByRole('button', { name: '登录' })
    await user.click(submit)
    await user.click(submit)
    expect(fetchMock).toHaveBeenCalledTimes(2)
    resolveLogin(session())
    expect(await screen.findByTestId('location')).toHaveTextContent('/projects')
  })

  it('blocks login interactions until bootstrap resolves and ignores a stale bootstrap result after login', async () => {
    const user = userEvent.setup()
    let resolveMe!: (value: Response) => void
    const delayedMe = new Promise<Response>((resolve) => { resolveMe = resolve })
    const fetchMock = vi.fn().mockReturnValueOnce(delayedMe).mockResolvedValueOnce(session('new-user'))
    vi.stubGlobal('fetch', fetchMock)
    renderLogin()
    expect(screen.getByText('正在验证登录状态…')).toBeInTheDocument()
    expect(screen.queryByLabelText('用户名')).not.toBeInTheDocument()
    resolveMe(anonymous())
    await user.type(await screen.findByLabelText('用户名'), 'new-user')
    await user.type(screen.getByLabelText('密码'), 'password')
    await user.click(screen.getByRole('button', { name: '登录' }))
    expect(await screen.findByTestId('location')).toHaveTextContent('/projects')
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })

  it('redirects an authenticated user away from login after bootstrap', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(session()))
    renderApp(['/login'])
    expect(await screen.findByText('项目总览')).toBeInTheDocument()
  })

  it('shows a persistent logout failure message after clearing local content and redirecting', async () => {
    const user = userEvent.setup()
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(new Response(JSON.stringify({ detail: 'server unavailable' }), { status: 503 })))
    renderApp(['/projects'])
    await user.click(await screen.findByRole('button', { name: '退出登录' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('服务器退出登录失败')
    expect(screen.queryByText('项目总览')).not.toBeInTheDocument()
  })
})
