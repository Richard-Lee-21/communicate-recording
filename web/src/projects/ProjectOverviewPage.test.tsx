import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthProvider'
import { ProjectOverviewPage } from './ProjectOverviewPage'

function session() { return new Response(JSON.stringify({ user: { id: 'owner-1', username: 'owner', role: 'PROJECT_MANAGER' }, csrf_token: 'csrf-token' })) }
function projects(items: unknown[]) { return new Response(JSON.stringify(items)) }
function CurrentPath() { return <p data-testid="location">{useLocation().pathname}</p> }

function renderOverview() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/projects']}><AuthProvider><Routes>
        <Route path="/projects" element={<ProjectOverviewPage />} />
        <Route path="/projects/:projectId" element={<CurrentPath />} />
      </Routes></AuthProvider></MemoryRouter>
    </QueryClientProvider>,
  )
}

afterEach(() => { vi.unstubAllGlobals() })

describe('ProjectOverviewPage', () => {
  it('renders active project cards and enters the selected workspace', async () => {
    const user = userEvent.setup()
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(projects([{ id: 'alpha', name: 'Alpha', status: 'ACTIVE', created_at: '2026-08-13T02:00:00Z', ended_at: null }])))
    renderOverview()
    expect(await screen.findByRole('heading', { name: '项目总览' })).toBeInTheDocument()
    expect(await screen.findByText('Alpha')).toBeInTheDocument()
    expect(screen.getByText('进行中')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '进入项目 Alpha' }))
    expect(await screen.findByTestId('location')).toHaveTextContent('/projects/alpha')
  })

  it('shows an honest zero state when there are no projects', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(projects([])))
    renderOverview()
    expect(await screen.findByText('还没有可访问的项目')).toBeInTheDocument()
  })

  it('trims a project name and prevents duplicate pending submits', async () => {
    const user = userEvent.setup()
    let resolveCreate!: (response: Response) => void
    const pendingCreate = new Promise<Response>((resolve) => { resolveCreate = resolve })
    const fetchMock = vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(projects([])).mockReturnValueOnce(pendingCreate).mockResolvedValueOnce(projects([{ id: 'alpha', name: 'Alpha', status: 'ACTIVE', created_at: '2026-08-13T02:00:00Z', ended_at: null }]))
    vi.stubGlobal('fetch', fetchMock)
    renderOverview()
    await screen.findByText('还没有可访问的项目')
    await user.click(screen.getByRole('button', { name: '创建项目' }))
    await user.type(screen.getByLabelText('项目名称'), '  Alpha  ')
    const create = screen.getByRole('button', { name: '确认创建' })
    await user.click(create)
    await user.click(create)
    expect(fetchMock).toHaveBeenCalledTimes(3)
    const request = fetchMock.mock.calls[2]![1] as RequestInit
    expect(request.body).toBe(JSON.stringify({ name: 'Alpha' }))
    expect((request.headers as Headers).get('X-CSRF-Token')).toBe('csrf-token')
    resolveCreate(new Response(JSON.stringify({ id: 'alpha', name: 'Alpha', status: 'ACTIVE', created_at: '2026-08-13T02:00:00Z', ended_at: null }), { status: 201 }))
    expect(await screen.findByText('Alpha')).toBeInTheDocument()
  })

  it('keeps a fresh request error visible beside cached project cards', async () => {
    const user = userEvent.setup()
    const fetchMock = vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(projects([{ id: 'alpha', name: 'Alpha', status: 'ACTIVE', created_at: '2026-08-13T02:00:00Z', ended_at: null }])).mockResolvedValueOnce(new Response(JSON.stringify({ detail: '服务暂不可用' }), { status: 503 }))
    vi.stubGlobal('fetch', fetchMock)
    renderOverview()
    expect(await screen.findByText('Alpha')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: '刷新项目' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('服务暂不可用')
    expect(screen.getByText('Alpha')).toBeInTheDocument()
  })
})
