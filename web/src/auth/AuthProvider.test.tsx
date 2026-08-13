import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import { App } from '../app/App'
import { AuthProvider, useAuth } from './AuthProvider'

function renderApp() { return render(<MemoryRouter initialEntries={['/projects']}><AuthProvider><App /></AuthProvider></MemoryRouter>) }
function session() { return new Response(JSON.stringify({ user: { id: 'user-1', username: 'manager.test', role: 'PROJECT_MANAGER' }, csrf_token: 'csrf' })) }
function LoginProbe() {
  const { login, user } = useAuth()
  return <><button onClick={() => void login('fresh-user', 'password')}>test login</button><p>{user?.username}</p></>
}

describe('AuthProvider bootstrap failures', () => {
  it('renders an accessible retry screen for a 500 bootstrap failure and recovers', async () => {
    const user = userEvent.setup()
    const fetchMock = vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ detail: '服务器繁忙' }), { status: 500 })).mockResolvedValueOnce(session())
    vi.stubGlobal('fetch', fetchMock)
    renderApp()
    expect(await screen.findByRole('alert')).toHaveTextContent('无法验证登录状态')
    await user.click(screen.getByRole('button', { name: '重试' }))
    expect(await screen.findByText('项目总览')).toBeInTheDocument()
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })

  it('renders the retry screen for a network bootstrap failure', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('network unavailable')))
    renderApp()
    expect(await screen.findByRole('alert')).toHaveTextContent('无法验证登录状态')
  })

  it('ignores a stale bootstrap response after a successful login starts', async () => {
    const user = userEvent.setup()
    let resolveMe!: (value: Response) => void
    const delayedMe = new Promise<Response>((resolve) => { resolveMe = resolve })
    vi.stubGlobal('fetch', vi.fn().mockReturnValueOnce(delayedMe).mockResolvedValueOnce(new Response(JSON.stringify({ user: { id: 'fresh', username: 'fresh-user', role: 'PROJECT_MANAGER' }, csrf_token: 'fresh-csrf' }))))
    render(<AuthProvider><LoginProbe /></AuthProvider>)

    await user.click(screen.getByRole('button', { name: 'test login' }))
    expect(await screen.findByText('fresh-user')).toBeInTheDocument()
    resolveMe(session())
    await Promise.resolve()
    expect(screen.getByText('fresh-user')).toBeInTheDocument()
  })
})
