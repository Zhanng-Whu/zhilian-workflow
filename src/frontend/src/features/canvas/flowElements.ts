import { MarkerType, type Edge, type Node } from 'reactflow'
import { resolveEdgeActivity } from './edgeActivity'
import type { AIEdge, AINode, SelectedEntity } from '../../shared/types'
import type { ActiveEdgeState, GroupState, Memberships } from './canvasTypes'
import { EDGE_TYPE_COLORS } from './statusMeta'

interface GroupNodeCallbacks {
  onEditStart: () => void
  canEdit: boolean
  onResizeStart: (id: string, mx: number, my: number) => void
  onLabelChange: (id: string, label: string) => void
  onDelete: (id: string) => void
  onSelect: (id: string) => void
}

interface BuildFlowNodesInput {
  groups: GroupState[]
  aiNodes: AINode[]
  memberships: Memberships
  selected: SelectedEntity
  callbacks: GroupNodeCallbacks
}

export function buildFlowNodes({
  groups,
  aiNodes,
  memberships,
  selected,
  callbacks,
}: BuildFlowNodesInput): Node[] {
  const memberCounts: Record<string, number> = {}
  Object.values(memberships).forEach(gId => { memberCounts[gId] = (memberCounts[gId] || 0) + 1 })

  const groupRF: Node[] = groups.map(g => {
    const isSel = selected?.type === 'group' && selected.id === g.id
    return {
      id: g.id,
      type: 'group',
      position: g.position,
      style: {
        width: g.width,
        height: g.height,
        background: 'var(--group)',
        
        border: isSel ? "1px solid var(--primary)" : "1px solid var(--border-strong)",
        borderRadius: 10,
        boxShadow: isSel
          ? '0 0 0 2px var(--primary-soft)'
          : 'none',
      },
      data: {
        label: g.label,
        canEdit: callbacks.canEdit,
        onEditStart: callbacks.onEditStart,
        memberCount: memberCounts[g.id] || 0,
        onResizeStart: callbacks.onResizeStart,
        onLabelChange: callbacks.onLabelChange,
        onDelete: callbacks.onDelete,
        onSelect: callbacks.onSelect,
      },
      dragHandle: '.group-drag-handle',
      zIndex: -1,
      selectable: true,
    }
  })

  const aiRF: Node[] = aiNodes.map(n => {
    const groupId = memberships[n.id]
    const group = groupId ? groups.find(g => g.id === groupId) : null
    const position = group
      ? { x: n.positionX - group.position.x, y: n.positionY - group.position.y }
      : { x: n.positionX, y: n.positionY }

    return {
      id: n.id,
      type: 'aiNode',
      position,
      ...(group ? { parentNode: groupId } : {}),
      data: { ...n, selected: selected?.type === 'node' && selected.id === n.id },
      zIndex: 1,
    }
  })

  return [...groupRF, ...aiRF]
}

export function buildFlowEdges(
  aiEdges: AIEdge[],
  activeEdges: Record<string, ActiveEdgeState>,
  selected: SelectedEntity,
  now: number = Date.now(),
): Edge[] {
  return aiEdges.map(e => {
    const fwd = activeEdges[`${e.sourceNodeId}->${e.targetNodeId}`]
    const rev = activeEdges[`${e.targetNodeId}->${e.sourceNodeId}`]
    const { activity, isReverse } = resolveEdgeActivity(fwd, rev, now)
    const isActive = !!activity
    const isSelected = selected?.type === 'edge' && selected.id === e.id
    const activeColor = activity ? (EDGE_TYPE_COLORS[activity.messageType] || 'var(--primary)') : 'var(--edge)'
    const hasFiles = activity?.hasFiles ?? false
    const burst = activity?.burst ?? 0
    const stroke = isActive ? activeColor : isSelected ? 'var(--primary)' : 'var(--edge)'
    const marker = { type: MarkerType.ArrowClosed, width: 16, height: 16, color: stroke }


    return {
      id: e.id,
      source: e.sourceNodeId,
      target: e.targetNodeId,
      sourceHandle: 'bottom',
      targetHandle: 'top',
      type: 'dataEdge',
      animated: false,
      ...(isActive ? isReverse ? { markerStart: marker } : { markerEnd: marker } : {}),
      data: { active: isActive, messageType: activity?.messageType, hasFiles, color: stroke, reverse: isReverse, burst },
      style: {
        stroke,
        strokeWidth: isSelected || isActive ? 2 : 1.5,
      },
      zIndex: 2,
    }
  })
}
