import { useState } from 'react'
import { ApiError } from '../api/client'
import { useCreateProject } from './projectApi'

export function CreateProjectDialog({ onClose }: { onClose: () => void }) {
  const [name, setName] = useState('')
  const [error, setError] = useState<string | null>(null)
  const createProject = useCreateProject()
  const trimmedName = name.trim()
  async function submit(event: React.FormEvent) {
    event.preventDefault()
    if (trimmedName.length < 1 || trimmedName.length > 55) {
      setError('项目名称需为 1–55 个非空白字符')
      return
    }
    setError(null)
    try { await createProject.mutateAsync(trimmedName); onClose() } catch (reason) { setError(reason instanceof ApiError ? reason.detail : '创建项目失败') }
  }
  return <div className="dialog-backdrop" role="presentation"><section className="dialog" role="dialog" aria-modal="true" aria-labelledby="create-project-title">
    <h2 id="create-project-title">创建项目</h2>
  <form onSubmit={submit}><label>项目名称<input autoFocus maxLength={55} value={name} onChange={(event) => setName(event.target.value)} disabled={createProject.isPending} /></label>
      {error && <p className="alert" role="alert">{error}</p>}
      <div className="dialog-actions"><button type="button" className="secondary dark" onClick={onClose} disabled={createProject.isPending}>取消</button><button type="submit" disabled={createProject.isPending}>确认创建</button></div>
    </form>
  </section></div>
}
