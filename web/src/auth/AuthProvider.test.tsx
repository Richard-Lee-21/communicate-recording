import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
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

function SessionActionsProbe() {
  const { apiRequest, authenticationError, login, logout, user } = useAuth()
  return <>
    <p>{user?.username ?? 'anonymous'}</p>
    <button onClick={() => void logout()}>test logout</button>
    <button onClick={() => void apiRequest('/api/private').catch(() => undefined)}>test private</button>
    <button onClick={() => void login('user-b', 'password')}>test user B login</button>
    {authenticationError && <p role="alert">{authenticationError}</p>}
  </>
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
    render(<QueryClientProvider client={new QueryClient()}><AuthProvider><LoginProbe /></AuthProvider></QueryClientProvider>)

    await user.click(screen.getByRole('button', { name: 'test login' }))
    expect(await screen.findByText('fresh-user')).toBeInTheDocument()
    resolveMe(session())
    await Promise.resolve()
    expect(screen.getByText('fresh-user')).toBeInTheDocument()
  })

  it('exposes a callable apiRequest function from the provider context', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ detail: 'Not authenticated' }), { status: 401 })).mockResolvedValueOnce(new Response(JSON.stringify({ value: 'ok' }))))
    let apiRequest!: <T>(path: string, options?: ApiRequestOptions) => Promise<T>
    render(<QueryClientProvider client={new QueryClient()}><AuthProvider><RequestProbe onRequest={(request) => { apiRequest = request }} /></AuthProvider></QueryClientProvider>)
    await expect(apiRequest<{ value: string }>('/api/probe')).resolves.toEqual({ value: 'ok' })
  })

  it('invalidates a pending bootstrap response when unmounted', async () => {
    let resolveMe!: (value: Response) => void
    let resolveJson!: (value: unknown) => void
    let jsonReturned!: () => void
    const delayedMe = new Promise<Response>((resolve) => { resolveMe = resolve })
    const delayedJson = new Promise<unknown>((resolve) => { resolveJson = resolve })
    const completedJson = new Promise<void>((resolve) => { jsonReturned = resolve })
    vi.stubGlobal('fetch', vi.fn().mockReturnValue(delayedMe))
    let apiRequest!: <T>(path: string, options?: ApiRequestOptions) => Promise<T>
    const suppliedClient = new QueryClient()
    const view = render(<QueryClientProvider client={suppliedClient}><AuthProvider><RequestProbe onRequest={(request) => { apiRequest = request }} /></AuthProvider></QueryClientProvider>)
    view.unmount()
    const response = session()
    vi.spyOn(response, 'json').mockImplementation(async () => {
      const body = await delayedJson
      jsonReturned()
      return body
    })
    resolveMe(response)
    await waitFor(() => expect(response.json).toHaveBeenCalledOnce())
    resolveJson({ user: { id: 'user-1', username: 'manager.test', role: 'PROJECT_MANAGER' }, csrf_token: 'csrf' })
    await completedJson
    await Promise.resolve()
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ ok: true }))))
    await apiRequest('/api/after-unmount', { method: 'POST', csrf: true })
    expect((vi.mocked(fetch).mock.calls[0]![1]!.headers as Headers).get('X-CSRF-Token')).toBeNull()
  })

  it('clears the supplied client before user B can log in after logout', async () => {
    const user = userEvent.setup()
    const suppliedClient = new QueryClient()
    suppliedClient.setQueryData(['projects'], [{ id: 'user-a-project' }])
    vi.stubGlobal('fetch', vi.fn()
      .mockResolvedValueOnce(session())
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ user: { id: 'user-b', username: 'user-b', role: 'PROJECT_MANAGER' }, csrf_token: 'csrf-b' }))))
    render(<QueryClientProvider client={suppliedClient}><AuthProvider><SessionActionsProbe /></AuthProvider></QueryClientProvider>)

    expect(await screen.findByText('manager.test')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'test logout' }))
    expect(suppliedClient.getQueryData(['projects'])).toBeUndefined()
    await user.click(screen.getByRole('button', { name: 'test user B login' }))
    expect(await screen.findByText('user-b')).toBeInTheDocument()
    expect(suppliedClient.getQueryData(['projects'])).toBeUndefined()
  })

  it('clears the supplied client on 401 while retaining its visible detail', async () => {
    const user = userEvent.setup()
    const suppliedClient = new QueryClient()
    suppliedClient.setQueryData(['projects'], [{ id: 'user-a-project' }])
    vi.stubGlobal('fetch', vi.fn()
      .mockResolvedValueOnce(session())
      .mockResolvedValueOnce(new Response(JSON.stringify({ detail: '会话已过期，请重新登录' }), { status: 401 })))
    render(<QueryClientProvider client={suppliedClient}><AuthProvider><SessionActionsProbe /></AuthProvider></QueryClientProvider>)

    expect(await screen.findByText('manager.test')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'test private' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('会话已过期，请重新登录')
    expect(suppliedClient.getQueryData(['projects'])).toBeUndefined()
  })
})
