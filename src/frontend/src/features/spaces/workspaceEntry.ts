import type { Todo } from '../personal/types'

export interface WorkspaceEntry { nodeId: string; panel: 'overview' | 'requests' | 'approvals' }
export function todoEntry(todo: Todo): WorkspaceEntry | undefined {
  if (!todo.nodeId) return undefined
  return { nodeId: todo.nodeId, panel: todo.kind === 'MESSAGE_APPROVAL' ? 'approvals' : todo.kind === 'HUMAN_REQUEST' ? 'requests' : 'overview' }
}
