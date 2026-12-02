import { useEffect, useState } from 'react'
import { runtimeApi } from '../../shared/api/client'
import TaskOptionsFields from './TaskOptionsFields'
import { instructionError, optionsFromContract, parseContract } from './taskContract'
import type { InstructionView, TaskOptions } from './taskContract'
import './tasks.css'

export default function TaskInstructions({ taskId, revision, contractJson, editable }: {
  taskId: string; revision?: number; contractJson?: string; editable: boolean
}) {
  const [open, setOpen] = useState(false)
  const [view, setView] = useState<InstructionView | null>(null)
  const [editing, setEditing] = useState(false)
  const [raw, setRaw] = useState('')
  const [options, setOptions] = useState<TaskOptions>({})
  const [expected, setExpected] = useState(0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [refresh, setRefresh] = useState(0)
  useEffect(() => {
    if (!open) return
    let active = true
    runtimeApi.instructions(taskId).then(data => { if (active) setView(data) }).catch(e => { if (active) setError(instructionError(e)) })
    return () => { active = false }
  }, [open, taskId, revision, refresh])
  const contract = view?.contract || parseContract(contractJson)
  const currentRevision = view?.task.instructionRevision ?? revision ?? 0
  const terminal = view && ['DONE', 'FAILED', 'CANCELLED'].includes(view.task.status)
  return <section className="task-instructions" aria-label="当前任务要求">
    <button type="button" onClick={() => setOpen(!open)} aria-expanded={open}>当前要求 · {currentRevision ? `r${currentRevision}` : '历史任务'} {open ? '收起' : '查看与纠偏'}</button>
    {open && <div>
      {error && <p role="alert">{error}</p>}{notice && editable && <p role="status">{notice}</p>}
      {!contract.schemaVersion && <p>历史任务尚未绑定明确约束。修订后将按新版本执行。</p>}
      <p className="task-original">{contract.originalInstruction || '历史约定原文不可用'}</p>
      <dl className="task-facts">
        <div><dt>交付</dt><dd>{contract.deliveryKind === 'FILE' ? contract.format + ' 文件' : contract.deliveryKind === 'JSON' ? 'JSON 正文' : '文字正文'}{contract.exactItemCount ? ` · ${contract.exactItemCount} 条` : ''}</dd></div>
        <div><dt>业务文件 / 委派 / 外部读取</dt><dd>{[contract.allowFileWrites, contract.allowDelegation, contract.allowNetworkReads].map(x => x ? '允许' : '禁止').join(' / ')}</dd></div>
        <div><dt>采用资料</dt><dd>{contract.inputs?.length ? contract.inputs.map(i => <span key={i.artifactId}>{i.fileName} · v{i.version} · {i.sha256?.slice(0, 12)}<br /></span>) : '未指定固定版本资料'}</dd></div>
        <div><dt>长期记忆</dt><dd>{contract.schemaVersion ? '本任务暂不自动采用未经当前要求核验的历史记忆' : '沿用历史逻辑'}</dd></div>
      </dl>
      {!!contract.sourceSpans?.length && <p>已识别限制：{contract.sourceSpans.map(s => s.text).join('；')}</p>}
      <button type="button" onClick={() => { setRefresh(n => n + 1); setError('') }}>刷新当前要求</button>
      {editable && !terminal && view && !editing && <button type="button" onClick={() => { setRaw(contract.originalInstruction || ''); setOptions(optionsFromContract(contract)); setExpected(currentRevision); setEditing(true); setNotice('') }}>修订完整指令</button>}
      {editing && editable && !terminal && <form onSubmit={async e => {
        e.preventDefault(); setBusy(true); setError('')
        try { const next = await runtimeApi.reviseInstructions(taskId, { expectedRevision: expected, instruction: raw, reason: '用户在任务面板修订', options }); setView(next); setEditing(false); setNotice(`r${next.task.instructionRevision} 已生效，旧执行与审批已失效，主执行节点将重新规划。`) }
        catch (err) { setError(instructionError(err)) } finally { setBusy(false) }
      }}>
        <p>请填写完整新要求。提交后替换 r{expected}，保留旧记录，并使旧子任务、结果和审批失效。</p>
        <label>完整新指令<textarea rows={7} maxLength={20000} required value={raw} disabled={busy} onChange={e => setRaw(e.target.value)} /></label>
        <TaskOptionsFields value={options} onChange={setOptions} disabled={busy} />
        {currentRevision !== expected && <p role="alert">当前已是 r{currentRevision}。先核对上方最新要求，再合并你的修改。</p>}
        {currentRevision !== expected && <button type="button" onClick={() => setExpected(currentRevision)}>已合并，基于 r{currentRevision} 提交</button>}
        <button disabled={busy || !raw.trim() || currentRevision !== expected} type="submit">{busy ? '更新中…' : '保存新要求并重新规划'}</button>
        <button type="button" disabled={busy} onClick={() => setEditing(false)}>取消修改</button>
      </form>}
      {view && <details><summary>修订记录（{view.revisions.length}）</summary>{view.revisions.map(r => <div key={r.id}><p>r{r.revision} · {new Date(r.createdAt).toLocaleString()} · {r.changeReason || '修订要求'}</p><p className="task-original">{parseContract(r.contractJson).originalInstruction}</p></div>)}</details>}
    </div>}
  </section>
}
