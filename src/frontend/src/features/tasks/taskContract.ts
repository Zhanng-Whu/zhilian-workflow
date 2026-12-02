export interface TaskOptions {
  deliveryKind?: 'TEXT' | 'FILE' | 'JSON'
  format?: string
  allowFileWrites?: boolean
  allowDelegation?: boolean
  allowNetworkReads?: boolean
  allowExternalWrites?: boolean
  onlyPinnedInputs?: boolean
  exactItemCount?: number
  inputs?: Array<{ artifactId: string; version: number }>
}
export interface TaskContract extends TaskOptions {
  schemaVersion?: number
  revision?: number
  originalInstruction?: string
  allowCommands?: boolean
  allowCodeWrites?: boolean
  sourceSpans?: Array<{ rule: string; text: string }>
  inputs?: Array<{ artifactId: string; version: number; fileName?: string; sha256?: string }>
}
export interface InstructionView {
  task: { id: string; status: string; instructionRevision: number }
  contract: TaskContract
  legacy: boolean
  revisions: Array<{ id: string; revision: number; createdAt: string; changeReason?: string; contractJson: string }>
}
export function parseContract(raw?: string): TaskContract {
  try { return raw ? JSON.parse(raw) : {} } catch { return {} }
}
export function optionsFromContract(c: TaskContract): TaskOptions {
  return { deliveryKind: c.deliveryKind, format: c.format, allowFileWrites: c.allowFileWrites,
    allowDelegation: c.allowDelegation, allowNetworkReads: c.allowNetworkReads,
    allowExternalWrites: c.allowExternalWrites, onlyPinnedInputs: c.onlyPinnedInputs,
    exactItemCount: c.exactItemCount ?? undefined,
    inputs: c.inputs?.map(({ artifactId, version }) => ({ artifactId, version })) }
}
export function instructionError(error: any): string {
  return error?.response?.status === 409
    ? '任务或资料已有变化。请刷新当前要求，对照合并后重新提交；你的修改仍保留在下方。'
    : error?.response?.data?.error || '操作失败，请重试'
}
