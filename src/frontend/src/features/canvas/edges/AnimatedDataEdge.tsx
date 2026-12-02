import { BaseEdge, EdgeLabelRenderer, getBezierPath, type EdgeProps } from 'reactflow'

/** A brief message receipt indication. Node execution state is displayed on its card. */
export default function AnimatedDataEdge({ id, sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition, style, markerEnd, markerStart, selected, data }: EdgeProps) {
  const [edgePath, labelX, labelY] = getBezierPath({ sourceX, sourceY, sourcePosition, targetX, targetY, targetPosition, curvature: .3 })
  const animated = Boolean(data?.active)
  const color = String(data?.color || 'var(--edge)')
  const burst = Math.max(1, Math.min(6, Number(data?.burst || 1)))
  const labels: Record<string, string> = { CHAT: '消息已送达', APPROVAL_REQUEST: '已提交审批', APPROVAL_RESULT: '审批结果已送达', HELP_REQUEST: '已请求协助', SYSTEM_ERROR: '异常通知已送达' }
  const label = `${data?.hasFiles ? '附件已送达' : labels[String(data?.messageType)] || '消息已送达'}${burst > 1 ? ` · ${burst} 条` : ''}`
  return <>
    <BaseEdge id={id} path={edgePath} style={{ ...style, stroke: color, strokeWidth: selected || animated ? 2 : 1.5, opacity: selected || animated ? 1 : .8 }} markerEnd={markerEnd} markerStart={markerStart} />
    {animated && <>
      <path d={edgePath} className={`edge-message-motion${data?.reverse ? ' is-reverse' : ''}`} fill="none" stroke={color} strokeWidth="2.5" strokeDasharray="5 17" strokeLinecap="round" />
      <EdgeLabelRenderer><div className="edge-message-label nodrag nopan" style={{ transform: `translate(-50%, -50%) translate(${labelX}px,${labelY}px)`, borderColor: color }}><i style={{ background: color }} />{label}</div></EdgeLabelRenderer>
    </>}
  </>
}
