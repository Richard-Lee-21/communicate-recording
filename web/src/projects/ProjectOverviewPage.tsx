import { useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { ApiError } from '../api/client'
import { AppShell } from '../layout/AppShell'
import { CreateProjectDialog } from './CreateProjectDialog'
import { type Project, useProjects } from './projectApi'

function formatCreatedAt(value: string) { return new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'medium', timeStyle: 'short', hour12: false }).format(new Date(value)) }
function statusLabel(project: Project) { return project.status === 'ACTIVE' ? '进行中' : '已结束' }

export function ProjectOverviewPage() {
  const navigate = useNavigate()
  const projects = useProjects()
  const [isDialogOpen, setDialogOpen] = useState(false)
  const createButtonRef = useRef<HTMLButtonElement>(null)
  const errorDetail = projects.error instanceof ApiError ? projects.error.detail : projects.error ? '加载项目失败' : null
  return <AppShell><section className="page-heading"><div><p className="eyebrow">项目管理</p><h2>项目总览</h2><p className="muted">选择项目进入协作工作区。</p></div><div className="heading-actions"><button type="button" className="secondary dark" onClick={() => projects.refetch()} disabled={projects.isFetching}>刷新项目</button><button ref={createButtonRef} type="button" onClick={() => setDialogOpen(true)}>创建项目</button></div></section>
    {errorDetail && <p className="alert" role="alert">{errorDetail}</p>}
    {projects.isLoading && !projects.data ? <p className="muted">正在加载项目…</p> : null}
    {projects.data?.length === 0 ? <section className="empty-state"><h3>还没有可访问的项目</h3><p className="muted">创建一个项目开始组织协作。</p></section> : null}
    <div className="project-grid">{projects.data?.map((project) => <article className="project-card" key={project.id}><h3>{project.name}</h3><p><span className="status-chip">{statusLabel(project)}</span></p><p className="muted">创建于 {formatCreatedAt(project.created_at)}</p><button type="button" onClick={() => navigate(`/projects/${project.id}`)} aria-label={`进入项目 ${project.name}`}>进入项目</button></article>)}</div>
    {isDialogOpen && <CreateProjectDialog onClose={() => setDialogOpen(false)} opener={createButtonRef.current} />}
  </AppShell>
}
