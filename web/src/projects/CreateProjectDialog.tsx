import { useEffect, useRef, useState } from 'react'
import { ApiError } from '../api/client'
import { useCreateProject } from './projectApi'

export function CreateProjectDialog({ onClose, opener }: { onClose: () => void, opener: HTMLElement | null }) {
  const [name, setName] = useState('')
  const [error, setError] = useState<string | null>(null)
  const dialogRef = useRef<HTMLFormElement>(null)
  const createProject = useCreateProject()
  const trimmedName = name.trim()
  useEffect(() => () => opener?.focus(), [opener])
  async function submit(event: React.FormEvent) {
    event.preventDefault()
    if (trimmedName.length < 1 || trimmedName.length > 255) { setError('项目名称需为 1–255 个非空白字符'); return }
    setError(null)
    try { await createProject.mutateAsync(trimmedName); onClose() } catch (reason) { setError(reason instanceof ApiError ? reason.detail : '创建项目失败') }
  }
  function handleKeyDown(event: React.KeyboardEvent<HTMLFormElement>) {
    if (event.key === 'Escape') { event.preventDefault(); onClose(); return }
    if (event.key !== 'Tab') return
    const focusable = Array.from(dialogRef.current?.querySelectorAll<HTMLElement>('input:not([disabled]), button:not([disabled])') ?? [])
    const first = focusable[0]
    const last = focusable.at(-1)
    if (!first || !last) return
    if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus() }
    if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus() }
  }
  return <div className="dialog-backdrop" role="presentation"><section className="dialog" role="dialog" aria-modal="true" aria-labelledby="create-project-title">
    <h2 id="create-project-title">创建项目</h2>
    <form ref={dialogRef} onSubmit={submit} onKeyDown={handleKeyDown}><label>项目名称<input autoFocus maxLength={255} value={name} onChange={(event) => setName(event.target.value)} disabled={createProject.isPending} /></label>
      {error && <p className="alert" role="alert">{error}</p>}
      <div className="dialog-actions"><button type="button" className="secondary dark" onClick={onClose} disabled={createProject.isPending}>取消</button><button type="submit" disabled={createProject.isPending}>确认创建</button></div>
    </form>
  </section></div>
}
