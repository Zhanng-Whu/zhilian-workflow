export interface GroupState {
  id: string
  position: { x: number; y: number }
  width: number
  height: number
  label: string
}

export type Memberships = Record<string, string>

export interface ActiveEdgeState {
  messageType: string
  hasFiles: boolean
  expiry: number
  burst: number
}
