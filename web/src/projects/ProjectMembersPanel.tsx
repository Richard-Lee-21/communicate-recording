import { useState } from 'react'
import { ApiError } from '../api/client'
import { useAddProjectMember, useProjectMembers, useRemoveProjectMember } from './projectApi'

export function ProjectMembersPanel({ projectId, actorRole }: { projectId: string, actorRole: 'OWNER' | 'MANAGER' | undefined }) {
  const members = useProjectMembers(projectId)
  const addMember = useAddProjectMember(projectId)
  const removeMember = useRemoveProjectMember(projectId)
  const [username, setUsername] = useState('')
  const [error, setError] = useState<string | null>(null)
  const canManage = actorRole === 'OWNER'
  const detail = error ?? (members.error instanceof ApiError ? members.error.detail : members.error ? '加载成员失败' : null)
  async function add(event: React.FormEvent) {
    event.preventDefault()
    const candidate = username.trim()
    if (!candidate) { setError('请输入协作者用户名'); return }
    setError(null)
    try { await addMember.mutateAsync(candidate); setUsername('') } catch (reason) { setError(reason instanceof ApiError ? reason.detail : '添加协作者失败') }
  }
  async function remove(userId: string) {
    setError(null)
    try { await removeMember.mutateAsync(userId) } catch (reason) { setError(reason instanceof ApiError ? reason.detail : '移除协作者失败') }
  }
  return <section><div className="panel-heading"><div><h3>项目成员</h3><p className="muted">项目所有者可以管理协作者。</p></div></div>
    {detail && <p className="alert" role="alert">{detail}</p>}
    {canManage && <form className="member-form" onSubmit={add}><label>协作者用户名<input value={username} onChange={(event) => setUsername(event.target.value)} disabled={addMember.isPending} /></label><button type="submit" disabled={addMember.isPending}>添加协作者</button></form>}
    {members.isLoading && !members.data ? <p className="muted">正在加载成员…</p> : null}
    <ul className="member-list">{members.data?.map((member) => <li key={member.user_id}><span><strong>{member.username}</strong><small>{member.role === 'OWNER' ? '项目所有者' : '项目经理'}</small></span>{canManage && member.role !== 'OWNER' && <button type="button" className="danger" onClick={() => remove(member.user_id)} disabled={removeMember.isPending} aria-label={`移除 ${member.username}`}>移除</button>}</li>)}</ul>
  </section>
}
