/** Product workspace scope; file workspaces are resources inside this boundary. */
export interface RequestScope {
  accountId: string
  workspaceId: string
  generation: number
  signal: AbortSignal
}

let controller = new AbortController()
let scope: RequestScope = { accountId: '', workspaceId: '', generation: 0, signal: controller.signal }

export function getRequestScope(): Readonly<RequestScope> { return scope }

export function setRequestScope(accountId = '', workspaceId = '') {
  if (scope.accountId === accountId && scope.workspaceId === workspaceId) return
  controller.abort()
  controller = new AbortController()
  scope = { accountId, workspaceId, generation: scope.generation + 1, signal: controller.signal }
  window.dispatchEvent(new CustomEvent('coworker-workspace-changed'))
}

export function scopedStorageKey(key: string, snapshot = scope): string {
  if (!snapshot.accountId || !snapshot.workspaceId) throw new Error('请先选择工作空间')
  return `${key}:v2:${encodeURIComponent(snapshot.accountId)}:${encodeURIComponent(snapshot.workspaceId)}`
}
