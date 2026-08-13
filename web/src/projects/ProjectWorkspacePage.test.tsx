import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AuthProvider } from '../auth/AuthProvider'
import { ProjectWorkspacePage } from './ProjectWorkspacePage'

function session() { return new Response(JSON.stringify({ user: { id: 'owner-1', username: 'owner', role: 'PROJECT_MANAGER' }, csrf_token: 'csrf-token' })) }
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
})
