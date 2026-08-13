import { useParams } from 'react-router-dom'
import { ApiError } from '../api/client'
import { useAuth } from '../auth/AuthProvider'
import { AppShell } from '../layout/AppShell'
import { ProjectMembersPanel } from './ProjectMembersPanel'
import { useProject, useProjectMembers } from './projectApi'

const futureAreas = ['今日进度', '今日名单', '联系人', '工作席位', '审计日志']

export function ProjectWorkspacePage() {
  const { projectId = '' } = useParams()
  const { user } = useAuth()
  const project = useProject(projectId)
  const members = useProjectMembers(projectId)
  const actorMember = members.data?.find((member) => member.user_id === user?.id)
  const actorRole = actorMember?.role
  const isSystemAdmin = user?.role === 'SYSTEM_ADMIN'
  const error = project.error instanceof ApiError ? project.error.detail : project.error ? '加载项目失败' : null
  return <AppShell><section className="workspace-header"><div><p className="eyebrow">项目工作区</p><h2>{project.data?.name ?? '项目工作区'}</h2>{error && <p className="alert" role="alert">{error}</p>}</div></section>
    <div className="workspace-layout"><nav aria-label="项目功能"><span className="workspace-nav-current">项目成员</span>{futureAreas.map((area) => <span className="workspace-nav-future" key={area}>{area}<small>后续批次</small></span>)}</nav>
      <div><ProjectMembersPanel projectId={projectId} actorRole={actorRole} isSystemAdmin={isSystemAdmin} /><section className="progress-placeholder"><h3>今日进度</h3><p>今日进度将在名单批次接入</p></section></div></div>
  </AppShell>
}
