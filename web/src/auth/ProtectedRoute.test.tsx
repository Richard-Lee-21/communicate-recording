import { render, screen } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { expect, it, vi } from 'vitest'
import { useAuth } from './AuthProvider'
import { AuthProvider } from './AuthProvider'
import { ProtectedRoute } from './ProtectedRoute'

function CurrentPath() {
  return <p data-testid="location">{useLocation().pathname}</p>
}

it('redirects anonymous users to login', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ detail: 'Not authenticated' }), { status: 401 })))

  render(
    <QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={['/projects']}>
      <AuthProvider>
        <Routes>
          <Route path="/login" element={<CurrentPath />} />
          <Route element={<ProtectedRoute />}>
            <Route path="/projects" element={<p>private projects</p>} />
          </Route>
        </Routes>
      </AuthProvider>
    </MemoryRouter></QueryClientProvider>,
  )

  expect(await screen.findByTestId('location')).toHaveTextContent('/login')
})

function PrivateRequest() {
  const { client } = useAuth()
  return <button onClick={() => void client.request('/api/private').catch(() => undefined)}>refresh</button>
}

it('clears authenticated content and redirects after an API 401', async () => {
  const user = userEvent.setup()
  vi.stubGlobal(
    'fetch',
    vi.fn()
      .mockResolvedValueOnce(new Response(JSON.stringify({ user: { id: 'user-1', username: 'manager.test', role: 'PROJECT_MANAGER' }, csrf_token: 'csrf' })))
      .mockResolvedValueOnce(new Response(JSON.stringify({ detail: 'Not authenticated' }), { status: 401 })),
  )

  render(
    <QueryClientProvider client={new QueryClient()}><MemoryRouter initialEntries={['/projects']}>
      <AuthProvider>
        <Routes>
          <Route path="/login" element={<CurrentPath />} />
          <Route element={<ProtectedRoute />}>
            <Route path="/projects" element={<PrivateRequest />} />
          </Route>
        </Routes>
      </AuthProvider>
    </MemoryRouter></QueryClientProvider>,
  )

  await user.click(await screen.findByRole('button', { name: 'refresh' }))
  expect(await screen.findByTestId('location')).toHaveTextContent('/login')
})
