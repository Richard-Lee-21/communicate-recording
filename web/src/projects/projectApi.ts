import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useAuth } from '../auth/AuthProvider'

export interface Project {
  id: string
  name: string
  status: 'ACTIVE' | 'ENDED'
  created_at: string
  ended_at: string | null
}

export interface ProjectMember {
  user_id: string
  username: string
  role: 'OWNER' | 'MANAGER'
  is_active: boolean
}

export interface ProjectMemberCreate {
  username: string
  role: 'OWNER' | 'MANAGER'
}

const projectsKey = ['projects'] as const
const projectKey = (projectId: string) => ['projects', projectId] as const
const membersKey = (projectId: string) => ['projects', projectId, 'members'] as const

export function useProjects() {
  const { apiRequest, bootstrapState } = useAuth()
  return useQuery({ queryKey: projectsKey, queryFn: () => apiRequest<Project[]>('/api/projects'), enabled: bootstrapState === 'ready' })
}

export function useProject(projectId: string) {
  const { apiRequest, bootstrapState } = useAuth()
  return useQuery({ queryKey: projectKey(projectId), queryFn: () => apiRequest<Project>(`/api/projects/${projectId}`), enabled: bootstrapState === 'ready' && Boolean(projectId) })
}

export function useProjectMembers(projectId: string) {
  const { apiRequest, bootstrapState } = useAuth()
  return useQuery({ queryKey: membersKey(projectId), queryFn: () => apiRequest<ProjectMember[]>(`/api/projects/${projectId}/members`), enabled: bootstrapState === 'ready' && Boolean(projectId) })
}

export function useCreateProject() {
  const { apiRequest } = useAuth()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (name: string) => apiRequest<Project>('/api/projects', { method: 'POST', csrf: true, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ name }) }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: projectsKey }),
  })
}

export function useAddProjectMember(projectId: string) {
  const { apiRequest } = useAuth()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (member: ProjectMemberCreate) => apiRequest<ProjectMember>(`/api/projects/${projectId}/members`, { method: 'POST', csrf: true, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(member) }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: membersKey(projectId) }),
  })
}

export function useRemoveProjectMember(projectId: string) {
  const { apiRequest } = useAuth()
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (userId: string) => apiRequest<void>(`/api/projects/${projectId}/members/${userId}`, { method: 'DELETE', csrf: true }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: membersKey(projectId) }),
  })
}
