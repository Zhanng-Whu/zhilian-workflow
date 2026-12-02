import { Handle, Position } from 'reactflow'
import type { AINode } from '../../../shared/types'
import { nodeIdentity } from '../../../shared/ui/nodeIdentity'
import { STATUS_META } from '../statusMeta'

export default function NodeCard({ data }: { data: AINode & { selected: boolean } }) {
  const status = STATUS_META[data.status] || STATUS_META.IDLE
  const isHuman = data.type === 'HUMAN'
  const isIntegration = data.type === 'INTEGRATION'
  const identity = nodeIdentity(data)
  const role = isHuman ? '协作负责人' : isIntegration ? '小红书 · 平台服务' : roleSummary(data.prompt || '') || identity.label
  return <div className={`org-node-card${data.selected ? ' selected' : ''}`}>
    <Handle id="top" type="target" position={Position.Top} />
    <Handle id="bottom" type="source" position={Position.Bottom} />
    <Handle id="left" type="source" position={Position.Left} />
    <Handle id="right" type="source" position={Position.Right} />
    <div className={`org-node-icon ${isHuman ? 'human' : ''}${isIntegration ? ' integration' : ''}`} title={identity.label} aria-label={identity.label}>{identity.mark}</div>
    <div className="org-node-copy"><strong>{data.name}</strong><span>{role}</span><small><i style={{ background: status.color }} />{status.label}{data.departmentName ? ` · ${data.departmentName}` : ''}</small></div>
  </div>
}

function roleSummary(prompt: string) {
  const compact = prompt.replace(/\s+/g, ' ').trim()
  const match = compact.match(/你是([^，。,.]{2,18})/)
  const summary = match ? match[1] : compact
  return summary.length > 18 ? summary.slice(0, 18) + '…' : summary
}
