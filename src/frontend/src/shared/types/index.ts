export type NodeType = 'HUMAN' | 'AI' | 'INTEGRATION'
export type IntegrationProvider = 'XIAOHONGSHU'
export type NodeStatus = 'IDLE' | 'PROCESSING' | 'WAITING_INPUT' | 'WAITING_APPROVAL' | 'ERROR'
export type MessageType = 'CHAT' | 'HELP_REQUEST' | 'APPROVAL_REQUEST' | 'APPROVAL_RESULT' | 'SYSTEM_ERROR'
export type MessageIntent = 'LEGACY_CHAT' | 'TASK_ASSIGNMENT' | 'QUESTION' | 'QUESTION_ANSWER' |
  'PROGRESS_UPDATE' | 'BLOCKER' | 'RESULT_SUBMISSION' | 'RESULT_REVIEW' | 'HUMAN_REPORT' |
  'PERMISSION_REQUEST' | 'PERMISSION_RESULT' | 'APPROVAL_SUBMISSION' | 'APPROVAL_RESULT' |
  'HUMAN_INPUT_REQUEST' | 'HUMAN_INPUT_RESPONSE' | 'HUMAN_ACTION_REQUEST' |
  'HUMAN_ACTION_RESULT' | 'SYSTEM_ERROR'

export type HumanRequestType = 'DATA_INPUT' | 'FILE_INPUT' | 'CREDENTIAL_SETUP' |
  'HUMAN_ACTION' | 'PERMISSION' | 'DECISION'
export type HumanRequestStatus = 'OPEN' | 'PARTIAL' | 'RESPONDED' | 'CANCELLED' | 'EXPIRED'

export interface AINode {
  id: string
  name: string
  type: NodeType
  integrationProvider?: IntegrationProvider
  status: NodeStatus
  prompt?: string
  ownerAccountId?: string
  departmentId?: string
  departmentName?: string
  lastError?: string
  lastErrorAt?: string
  positionX: number
  positionY: number
  createdAt: string
}

export interface Account {
  id: string
  name: string
  username?: string
  email?: string
  role?: string
  enabled?: boolean
  lastLoginAt?: string
  createdAt: string
}

export type WorkspaceRole = 'OWNER' | 'ADMIN' | 'MEMBER' | 'READER'
export interface ProductWorkspace {
  id: string
  name: string
  status: string
  role: WorkspaceRole
  capabilities: string[]
  createdByAccountId?: string
  creationSource?: 'USER' | 'AUTO_PERSONAL' | 'LEGACY_UNKNOWN'
  description?: string
  iconUrl?: string
  boardId?: string
  memberCount?: number
  createdAt?: string
}
export interface WorkspaceMember {
  accountId: string
  workspaceId?: string
  username?: string
  name?: string
  role: WorkspaceRole
  capabilities?: string[]
  enabled?: boolean
  createdAt?: string
  account?: Account
}
export interface XiaohongshuCapabilities {
  tools?: Array<string | { name: string }>
  searchPaginationSupported?: boolean
  noteCommentsSupported?: boolean
  completeCommentInboxSupported?: boolean
  schedulingMode?: string
  [key: string]: unknown
}

export interface AuthResult {
  account: Account
  token: string
  expiresAt: string
}

export interface AIEdge {
  id: string
  sourceNodeId: string
  targetNodeId: string
  createdAt: string
}

export interface Message {
  instructionRevision?: number
  artifactManifestJson?: string
  id: string
  fromNodeId: string
  toNodeId: string
  content: string
  taskId?: string
  parentMessageId?: string
  summary?: string
  round?: number
  type: MessageType
  intent?: MessageIntent
  assignmentId?: string
  requiresResponse?: boolean
  structuredPayload?: string
  attachments?: string
  thinkingContent?: string
  processed: boolean
  executionRequired: boolean
  createdAt: string
}

export type IntegrationAuthStatus = 'UNKNOWN' | 'NOT_AUTHENTICATED' | 'QR_PENDING' |
  'AUTHENTICATED' | 'EXPIRED' | 'ERROR'

export type XiaohongshuSyncStatus = 'PENDING' | 'SYNCING' | 'READY' | 'ERROR'

export interface XiaohongshuSyncMetadata {
  retryPending?: boolean
  consecutiveFailures?: number
  retryAfterMillis?: number
  jobId?: string
  queuedAt?: string
  startedAt?: string
  queueMillis?: number
  remoteMillis?: number
  connectionId?: string
  accountGeneration?: number
  syncStatus?: XiaohongshuSyncStatus
  stale?: boolean
  lastSyncedAt?: string
  lastSyncError?: string
}

export interface XiaohongshuConnectionStatus extends XiaohongshuSyncMetadata {
  accountId?: string
  accountGeneration?: number
  nodeId: string
  provider: 'XIAOHONGSHU'
  authStatus: IntegrationAuthStatus
  accountName?: string
  lastCheckedAt?: string
  lastAuthenticatedAt?: string
  lastError?: string
  qrCodeDataUrl?: string
  expiresInSeconds?: number
}

export interface XiaohongshuSearchResult {
  noteRef: string
  title: string
  author: string
  type: string
  likedCount?: string
  coverUrl?: string
}

export interface XiaohongshuSearchResponse extends XiaohongshuSyncMetadata {
  items: XiaohongshuSearchResult[]
}

export interface XiaohongshuNoteResponse extends XiaohongshuSyncMetadata {
  data: Record<string, unknown> | null
}

export interface XiaohongshuAccountNote {
  noteRef: string
  title: string
  author?: string
  type?: string
  likedCount?: string
  commentCount?: string
  coverUrl?: string
}

export interface XiaohongshuProfile extends XiaohongshuSyncMetadata {
  userBasicInfo?: {
    gender?: number
    ipLocation?: string
    desc?: string
    nickname?: string
    redId?: string
  }
  interactions?: Array<{
    type?: string
    name?: string
    count?: string
  }>
  notes?: XiaohongshuAccountNote[]
  feeds?: Array<Record<string, unknown>> | null
}

export type PublicationStatus = 'PENDING_REVIEW' | 'CHANGES_REQUESTED' | 'APPROVED' |
  'PUBLISHING' | 'SCHEDULED' | 'PUBLISHED' | 'FAILED' | 'NEEDS_RECONCILIATION' | 'CANCELLED'

export interface PublicationDraft {
  id: string
  integrationNodeId: string
  requesterNodeId: string
  taskId?: string
  title: string
  content: string
  tags: string[]
  visibility: 'PUBLIC' | 'PRIVATE' | 'MUTUAL_FRIENDS'
  originalContent: boolean
  scheduleAt?: string
  scheduleTimezone?: string
  targetConnectionId?: string
  targetAccountId?: string
  targetAccountGeneration?: number
  revision?: number
  history?: DraftHistoryEntry[]
  status: PublicationStatus
  rejectionReason?: string
  externalNoteId?: string
  externalNoteUrl?: string
  lastError?: string
  createdAt: string
  updatedAt: string
  publishedAt?: string
  version: number
  assets: Array<{ id: string; artifactId: string; previewUrl?: string; fileName: string; sortOrder: number }>
}

export interface DraftHistoryEntry {
  action: string
  revision: number
  actorAccountId?: string
  at: string
  reason?: string
  title?: string
  content?: string
  targetAccountId?: string
}

export interface XiaohongshuReplyDraft {
  targetConnectionId?: string
  targetAccountId?: string
  targetAccountGeneration?: number
  revision?: number
  historyJson?: string
  id: string
  integrationNodeId: string
  requesterNodeId: string
  taskId?: string
  commentId: string
  commentPreview?: string
  content: string
  status: PublicationStatus
  rejectionReason?: string
  lastError?: string
  createdAt: string
  updatedAt: string
  version: number
}

export interface HumanRequest {
  id: string
  taskId: string
  assignmentId?: string
  requesterNodeId: string
  targetHumanNodeId: string
  assigneeAccountId: string
  requestMessageId: string
  responseMessageId?: string
  type: HumanRequestType
  status: HumanRequestStatus
  title: string
  description: string
  responseSchemaJson?: string
  responseContent?: string
  credentialRef?: string
  attachmentsJson?: string
  resumeInstruction?: string
  deadlineAt?: string
  createdAt: string
  updatedAt: string
  respondedAt?: string
}

export interface Artifact {
  id: string
  nodeId: string
  fileName: string
  fileType: string
  sourceNodeId: string
  fileSize: number
  version: number
  createdAt: string
  updatedAt: string
}

export interface ExecutionRun {
  id: string
  nodeId: string
  taskId?: string
  triggerMessageId?: string
  contextSnapshotId?: string
  roundNumber: number
  status: string
  errorMessage?: string
  thinkingContent?: string
  thinkingUpdatedAt?: string
  startedAt: string
  finishedAt?: string
}

export interface MemoryFact {
  id: string
  nodeId: string
  taskId?: string
  sourceMessageId?: string
  factType: string
  content: string
  weight: number
  createdAt: string
  updatedAt: string
}

export interface ContextSnapshot {
  id: string
  nodeId: string
  taskId?: string
  runId?: string
  content: string
  messageCount: number
  estimatedTokens: number
  createdAt: string
}

export interface NodeMemory {
  nodeId: string
  triggerMessages?: Message[]
  files: Record<string, string>
  recentRuns: ExecutionRun[]
  recentSnapshots: ContextSnapshot[]
  facts: MemoryFact[]
}

export interface TaskWorkflowAssignment {
  instructionRevision?: number
  id: string
  taskId: string
  parentAssignmentId?: string
  assignerNodeId: string
  assignerName: string
  assigneeNodeId: string
  assigneeName: string
  objective: string
  status: string
  createdAt: string
  updatedAt: string
  completedAt?: string
}

export interface TaskWorkflowTask {
  lastError?: string
  attempts?: Array<{ id: string; instruction_revision: number; kind: string; status: string; provider_ms: number; started_at: string; error_code?: string }>
  instructionRevision?: number
  contractJson?: string
  id: string
  title: string
  status: string
  originNodeId?: string
  coordinatorNodeId?: string
  currentNodeId?: string
  roundCount: number
  createdAt: string
  updatedAt: string
  completedAt?: string
  assignments: TaskWorkflowAssignment[]
}

export interface NodeWorkflow {
  nodeId: string
  tasks: TaskWorkflowTask[]
}

export interface GeneratedDepartment {
  id: string
  name: string
  positionX: number
  positionY: number
  width: number
  height: number
  nodeIds: string[]
}

export interface CanvasGenerationResult {
  summary: string
  steps: string[]
  departments: GeneratedDepartment[]
  nodes: AINode[]
  edges: AIEdge[]
}

export type SelectedEntity =
  | { type: 'node'; id: string }
  | { type: 'edge'; id: string }
  | { type: 'group'; id: string }
  | null

export interface XiaohongshuDraftPage<T> {
  items: T[]
  nextCursor: string | null
  hasMore: boolean
  pendingCount: number
}
