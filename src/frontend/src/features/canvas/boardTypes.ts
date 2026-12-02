import type { AIEdge, AINode } from '../../shared/types'
import type { GroupState, Memberships } from './canvasTypes'
export interface BoardLayout {
  groups: GroupState[]
  memberships: Memberships
  edgeHandles: Record<string, { sh?: string; th?: string }>
}
export interface BoardSnapshot {
  id: string
  workspaceId: string
  revision: number
  layout: BoardLayout
  nodes: AINode[]
  edges: AIEdge[]
  capabilities: string[]
  updatedAt: string
}
export type NodePositions = Record<string, { x: number; y: number }>
