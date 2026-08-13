import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, expect, it, vi } from 'vitest'
import { App } from '../app/App'
import { AuthProvider } from '../auth/AuthProvider'

function session() { return new Response(JSON.stringify({ user: { id: 'owner-1', username: 'owner', role: 'PROJECT_MANAGER' }, csrf_token: 'csrf-token' })) }

afterEach(() => vi.unstubAllGlobals())

it('redirects a project mutation 401 to login with the server detail and clears protected content', async () => {
  const user = userEvent.setup()
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(new Response(JSON.stringify([]))).mockResolvedValueOnce(new Response(JSON.stringify({ detail: '会话已过期，请重新登录' }), { status: 401 })))
  render(<QueryClientProvider client={queryClient}><MemoryRouter initialEntries={['/projects']}><AuthProvider><App /></AuthProvider></MemoryRouter></QueryClientProvider>)
  await user.click(await screen.findByRole('button', { name: '创建项目' }))
  await user.type(screen.getByLabelText('项目名称'), 'Alpha')
  await user.click(screen.getByRole('button', { name: '确认创建' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('会话已过期，请重新登录')
  expect(screen.queryByText('项目总览')).not.toBeInTheDocument()
})
