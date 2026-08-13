import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import { App } from '../app/App'
import { queryClient } from '../app/queryClient'
import { AuthProvider, useAuth } from './AuthProvider'
import type { ApiRequestOptions } from '../api/client'

function renderApp() { return render(<QueryClientProvider client={queryClient}><MemoryRouter initialEntries={['/projects']}><AuthProvider><App /></AuthProvider></MemoryRouter></QueryClientProvider>) }
function session() { return new Response(JSON.stringify({ user: { id: 'user-1', username: 'manager.test', role: 'PROJECT_MANAGER' }, csrf_token: 'csrf' })) }
function LoginProbe() {
  const { login, user } = useAuth()
  return <><button onClick={() => void login('fresh-user', 'password')}>test login</button><p>{user?.username}</p></>
}

function RequestProbe({ onRequest }: { onRequest: (request: <T>(path: string, options?: ApiRequestOptions) => Promise<T>) => void }) {
  const { apiRequest } = useAuth()
  onRequest(apiRequest)
  return null
}

describe('AuthProvider bootstrap failures', () => {
  it('renders an accessible retry screen for a 500 bootstrap failure and recovers', async () => {
    const user = userEvent.setup()
    const fetchMock = vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ detail: '服务器繁忙' }), { status: 500 })).mockResolvedValueOnce(session()).mockResolvedValueOnce(new Response(JSON.stringify([])))
    vi.stubGlobal('fetch', fetchMock)
    renderApp()
    expect(await screen.findByRole('alert')).toHaveTextContent('无法验证登录状态')
    await user.click(screen.getByRole('button', { name: '重试' }))
    expect(await screen.findByText('项目总览')).toBeInTheDocument()
    expect(fetchMock).toHaveBeenCalledTimes(3)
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

  it('exposes a callable apiRequest function from the provider context', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ detail: 'Not authenticated' }), { status: 401 })).mockResolvedValueOnce(new Response(JSON.stringify({ value: 'ok' }))))
    let apiRequest!: <T>(path: string, options?: ApiRequestOptions) => Promise<T>
    render(<AuthProvider><RequestProbe onRequest={(request) => { apiRequest = request }} /></AuthProvider>)
    await expect(apiRequest<{ value: string }>('/api/probe')).resolves.toEqual({ value: 'ok' })
  })

  it('invalidates a pending bootstrap response when unmounted', async () => {
    let resolveMe!: (value: Response) => void
    const delayedMe = new Promise<Response>((resolve) => { resolveMe = resolve })
    vi.stubGlobal('fetch', vi.fn().mockReturnValue(delayedMe))
    let apiRequest!: <T>(path: string, options?: ApiRequestOptions) => Promise<T>
    const view = render(<AuthProvider><RequestProbe onRequest={(request) => { apiRequest = request }} /></AuthProvider>)
    view.unmount()
    resolveMe(session())
    await Promise.resolve()
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ ok: true }))))
    await apiRequest('/api/after-unmount', { method: 'POST', csrf: true })
    expect((vi.mocked(fetch).mock.calls[0]![1]!.headers as Headers).get('X-CSRF-Token')).toBeNull()
  })
})
