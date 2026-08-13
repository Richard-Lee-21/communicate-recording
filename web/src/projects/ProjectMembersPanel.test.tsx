import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthProvider'
import { ProjectMembersPanel } from './ProjectMembersPanel'

function session(role = 'PROJECT_MANAGER') { return new Response(JSON.stringify({ user: { id: 'owner-1', username: 'owner', role }, csrf_token: 'csrf-token' })) }
const memberList = [{ user_id: 'owner-1', username: 'owner', role: 'OWNER', is_active: true }, { user_id: 'manager-2', username: 'manager', role: 'MANAGER', is_active: true }]
function renderMembers(actorRole: 'OWNER' | 'MANAGER' | undefined, isSystemAdmin = false) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(<QueryClientProvider client={queryClient}><MemoryRouter><AuthProvider><ProjectMembersPanel projectId="alpha" actorRole={actorRole} isSystemAdmin={isSystemAdmin} /></AuthProvider></MemoryRouter></QueryClientProvider>)
}

afterEach(() => { vi.unstubAllGlobals() })

describe('ProjectMembersPanel', () => {
  it('allows an owner to add and remove collaborators with CSRF protection', async () => {
    const user = userEvent.setup()
    const fetchMock = vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(new Response(JSON.stringify(memberList))).mockResolvedValueOnce(new Response(JSON.stringify({ user_id: 'new-3', username: 'new.manager', role: 'MANAGER', is_active: true }), { status: 201 })).mockResolvedValueOnce(new Response(JSON.stringify([...memberList, { user_id: 'new-3', username: 'new.manager', role: 'MANAGER', is_active: true }]))).mockResolvedValueOnce(new Response(null, { status: 204 })).mockResolvedValueOnce(new Response(JSON.stringify(memberList)))
    vi.stubGlobal('fetch', fetchMock)
    renderMembers('OWNER')
    expect(await screen.findByText('manager')).toBeInTheDocument()
    await user.type(screen.getByLabelText('协作者用户名'), '  new.manager  ')
    await user.click(screen.getByRole('button', { name: '添加协作者' }))
    expect(await screen.findByText('new.manager')).toBeInTheDocument()
    expect(fetchMock.mock.calls[2]![1]).toMatchObject({ method: 'POST', body: JSON.stringify({ username: 'new.manager', role: 'MANAGER' }) })
    expect((fetchMock.mock.calls[2]![1]!.headers as Headers).get('X-CSRF-Token')).toBe('csrf-token')
    await user.click(screen.getByRole('button', { name: '移除 manager' }))
    expect(fetchMock.mock.calls[4]![1]).toMatchObject({ method: 'DELETE' })
    expect((fetchMock.mock.calls[4]![1]!.headers as Headers).get('X-CSRF-Token')).toBe('csrf-token')
  })

  it('hides owner-only member controls for managers while retaining the member list', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(new Response(JSON.stringify(memberList))))
    renderMembers('MANAGER')
    expect(await screen.findByText('manager')).toBeInTheDocument()
    expect(screen.queryByLabelText('协作者用户名')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /移除/ })).not.toBeInTheDocument()
  })

  it('lets a system administrator choose owner when adding a repair membership', async () => {
    const user = userEvent.setup()
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(session('SYSTEM_ADMIN'))
      .mockResolvedValueOnce(new Response(JSON.stringify(memberList)))
      .mockResolvedValueOnce(new Response(JSON.stringify({ user_id: 'new-owner', username: 'repair.owner', role: 'OWNER', is_active: true }), { status: 201 }))
      .mockResolvedValueOnce(new Response(JSON.stringify([...memberList, { user_id: 'new-owner', username: 'repair.owner', role: 'OWNER', is_active: true }])))
    vi.stubGlobal('fetch', fetchMock)
    renderMembers(undefined, true)
    await screen.findByText('manager')
    expect(screen.getByLabelText('成员角色')).toBeInTheDocument()
    await user.type(screen.getByLabelText('协作者用户名'), 'repair.owner')
    await user.selectOptions(screen.getByLabelText('成员角色'), 'OWNER')
    await user.click(screen.getByRole('button', { name: '添加项目成员' }))
    expect(fetchMock.mock.calls[2]![1]).toMatchObject({
      method: 'POST',
      body: JSON.stringify({ username: 'repair.owner', role: 'OWNER' }),
    })
  })

  it('shows API detail errors in an alert', async () => {
    const user = userEvent.setup()
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(new Response(JSON.stringify(memberList))).mockResolvedValueOnce(new Response(JSON.stringify({ detail: '成员已在项目中' }), { status: 409 })))
    renderMembers('OWNER')
    await screen.findByText('manager')
    await user.type(screen.getByLabelText('协作者用户名'), 'manager')
    await user.click(screen.getByRole('button', { name: '添加协作者' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('成员已在项目中')
  })

  it.each([403, 404, 409, 422])('keeps cached members and shows a %i mutation detail', async (status) => {
    const user = userEvent.setup()
    const detail = `status ${status}`
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(session()).mockResolvedValueOnce(new Response(JSON.stringify(memberList))).mockResolvedValueOnce(new Response(JSON.stringify({ detail }), { status })))
    renderMembers('OWNER')
    await screen.findByText('manager')
    await user.type(screen.getByLabelText('协作者用户名'), 'candidate')
    await user.click(screen.getByRole('button', { name: '添加协作者' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(detail)
    expect(screen.getByText('manager')).toBeInTheDocument()
  })
})
