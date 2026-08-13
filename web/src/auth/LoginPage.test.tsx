import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from './AuthProvider'
import { LoginPage } from './LoginPage'

function CurrentPath() {
  return <p data-testid="location">{useLocation().pathname}</p>
}

function renderLogin() {
  return render(
    <MemoryRouter initialEntries={['/login']}>
      <AuthProvider>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/projects" element={<CurrentPath />} />
        </Routes>
      </AuthProvider>
    </MemoryRouter>,
  )
}

describe('LoginPage', () => {
  beforeEach(() => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ detail: 'Not authenticated' }), { status: 401 })))
  })

  it('redirects to projects after a successful login', async () => {
    const user = userEvent.setup()
    vi.mocked(fetch)
      .mockResolvedValueOnce(new Response(JSON.stringify({ detail: 'Not authenticated' }), { status: 401 }))
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ user: { id: 'user-1', username: 'manager.test', role: 'PROJECT_MANAGER' }, csrf_token: 'csrf' })),
      )
    renderLogin()

    await user.type(await screen.findByLabelText('用户名'), 'manager.test')
    await user.type(screen.getByLabelText('密码'), 'correct-password')
    await user.click(screen.getByRole('button', { name: '登录' }))

    expect(await screen.findByTestId('location')).toHaveTextContent('/projects')
  })

  it('keeps an invalid-login error visible', async () => {
    const user = userEvent.setup()
    vi.mocked(fetch)
      .mockResolvedValueOnce(new Response(JSON.stringify({ detail: 'Not authenticated' }), { status: 401 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ detail: '用户名或密码错误' }), { status: 401 }))
    renderLogin()

    await user.type(await screen.findByLabelText('用户名'), 'manager.test')
    await user.type(screen.getByLabelText('密码'), 'wrong-password')
    await user.click(screen.getByRole('button', { name: '登录' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('用户名或密码错误')
  })
})
