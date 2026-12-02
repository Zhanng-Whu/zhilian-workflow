import type { TaskOptions } from './taskContract'

export default function TaskOptionsFields({ value, onChange, disabled = false }: {
  value: TaskOptions; onChange: (value: TaskOptions) => void; disabled?: boolean
}) {
  return <fieldset className="task-options" disabled={disabled}>
    <legend>交付与操作范围</legend>
    <label>交付形式<select value={value.deliveryKind === 'FILE' ? `FILE:${value.format || 'ANY'}` : value.deliveryKind || ''}
      onChange={e => { const [kind, format] = e.target.value.split(':'); onChange({ ...value, deliveryKind: kind as TaskOptions['deliveryKind'] || undefined, format: format || undefined }) }}>
      <option value="">根据完整指令识别</option><option value="TEXT">仅文字，无附件</option><option value="JSON">JSON 正文</option>
      <option value="FILE:MD">Markdown 文件</option><option value="FILE:DOCX">Word 文件</option><option value="FILE:TXT">TXT 文件</option><option value="FILE:ANY">其他文件</option>
    </select></label>
    {(['allowFileWrites', 'allowDelegation', 'allowNetworkReads', 'allowExternalWrites'] as const).map((key, i) =>
      <label key={key}>{['创建或修改业务文件', '委派给其他 AI', '读取外部资料', '提交外部发布稿'][i]}
        <select value={value[key] === undefined ? '' : String(value[key])} onChange={e => onChange({ ...value, [key]: e.target.value === '' ? undefined : e.target.value === 'true' })}>
          <option value="">按原文限制</option><option value="false">禁止</option><option value="true">允许</option>
        </select>
      </label>)}
    <label>正文条目数（可不填）<input type="number" min={1} max={20} value={value.exactItemCount ?? ''}
      onChange={e => onChange({ ...value, exactItemCount: e.target.value ? Number(e.target.value) : undefined })} /></label>
    <label><input type="checkbox" checked={value.onlyPinnedInputs || false} onChange={e => onChange({ ...value, onlyPinnedInputs: e.target.checked })} />仅使用指定版本的文本附件</label>
    <small>原文的明确禁止项优先。命令执行暂未开放；发布稿仍需人工审核。每条正文独立一行，条目数不包含额外标题。</small>
  </fieldset>
}
