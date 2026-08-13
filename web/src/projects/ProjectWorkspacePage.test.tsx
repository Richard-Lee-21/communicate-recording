import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthProvider'
import { ProjectWorkspacePage } from './ProjectWorkspacePage'

function session(role = 'PROJECT_MANAGER') { return new Response(JSON.stringify({ user: { id: 'owner-1', username: 'owner', role }, csrf_token: 'csrf-token' })) }
function renderWorkspace() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(<QueryClientProvider client={queryClient}><MemoryRouter initialEntries={['/projects/missing']}><AuthProvider><Routes><Route path="/projects/:projectId" element={<ProjectWorkspacePage />} /></Routes></AuthProvider></MemoryRouter></QueryClientProvider>)
}

afterEach(() => vi.unstubAllGlobals())

describe('ProjectWorkspacePage', () => {
  it('renders a project GET 404 detail in an accessible alert', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(new Response(JSON.stringify({ detail: '项目不存在' }), { status: 404 })).mockResolvedValueOnce(new Response(JSON.stringify({ detail: '项目不存在' }), { status: 404 })))
    renderWorkspace()
    expect(await screen.findByRole('alert')).toHaveTextContent('项目不存在')
  })

  it('shows member management controls to a system administrator without project membership', async () => {
    vi.stubGlobal('fetch', vi.fn((input: string | URL | Request) => {
      const path = String(input)
      if (path === '/api/auth/me') return Promise.resolve(session('SYSTEM_ADMIN'))
      if (path.endsWith('/members')) return Promise.resolve(new Response(JSON.stringify([{ user_id: 'manager-1', username: 'manager', role: 'MANAGER', is_active: true }])))
      return Promise.resolve(new Response(JSON.stringify({ id: 'missing', name: 'Admin Project', status: 'ACTIVE', created_at: '2026-08-13T02:00:00Z', ended_at: null })))
    }))
    renderWorkspace()
    expect(await screen.findByLabelText('协作者用户名')).toBeInTheDocument()
    expect(screen.getByLabelText('成员角色')).toBeInTheDocument()
  })
})
