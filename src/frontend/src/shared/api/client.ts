import type { TaskOptions, InstructionView } from '../../features/tasks/taskContract'
import type { MessagePage } from '../../features/chat/messagePages'
import axios, { CanceledError } from 'axios'
import { getRequestScope, setRequestScope } from './scope'
import { combineAbortSignals } from '../lib/abortSignals'
import type { XiaohongshuDraftPage, AINode, AIEdge, Message, Artifact, NodeMemory, NodeWorkflow, Account, CanvasGenerationResult, AuthResult, HumanRequest, XiaohongshuConnectionStatus, XiaohongshuNoteResponse, XiaohongshuProfile, XiaohongshuSearchResponse, PublicationDraft, XiaohongshuReplyDraft, ProductWorkspace, WorkspaceMember, WorkspaceRole, XiaohongshuCapabilities } from '../types'

export type DocxPreviewBlock =
  | { type: 'heading'; level?: number; text: string }
  | { type: 'paragraph'; text: string }
  | { type: 'table'; rows: string[][] }

export interface DocxPreview {
  fileName: string
  blocks: DocxPreviewBlock[]
}

export const api = axios.create({ baseURL: '/api' })
const requestCleanup = new WeakMap<object, () => void>()
function releaseRequest(config?: object) { if (config) { requestCleanup.get(config)?.(); requestCleanup.delete(config) } }
const AUTH_TOKEN_KEY = 'coworker_auth_token'

export function getAuthToken() {
  return localStorage.getItem(AUTH_TOKEN_KEY)
}

export function setAuthToken(token: string | null) {
  if (token) localStorage.setItem(AUTH_TOKEN_KEY, token)
  else { localStorage.removeItem(AUTH_TOKEN_KEY); setRequestScope() }
}

api.interceptors.request.use(config => {
  const token = getAuthToken()
  ;(config as typeof config & { authTokenAtDispatch: string | null }).authTokenAtDispatch = token
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  const snapshot = getRequestScope()
  if (snapshot.workspaceId) config.headers['X-Workspace-Id'] = snapshot.workspaceId
  if (!String(config.url || '').startsWith('/auth/')) {
    if (config.signal && config.signal !== snapshot.signal) {
      const combined = combineAbortSignals(config.signal as AbortSignal, snapshot.signal)
      config.signal = combined.signal; requestCleanup.set(config, combined.dispose)
    } else config.signal = snapshot.signal
    ;(config as typeof config & { scopeGeneration: number }).scopeGeneration = snapshot.generation
  }
  return config
}, undefined, { synchronous: true })

api.interceptors.response.use(
  response => {
    releaseRequest(response.config)
    const authSnapshot = (response.config as typeof response.config & { authTokenAtDispatch: string | null }).authTokenAtDispatch
    if (authSnapshot !== getAuthToken()) throw new CanceledError('登录会话已更换')
    const generation = (response.config as typeof response.config & { scopeGeneration?: number }).scopeGeneration
    if (generation !== undefined && generation !== getRequestScope().generation) throw new CanceledError('工作空间已切换')
    return response
  },
  error => {
    releaseRequest(error.config)
    if (error.config && error.config.authTokenAtDispatch !== getAuthToken()) return Promise.reject(new CanceledError('登录会话已更换'))
    const generation = error.config?.scopeGeneration
    if (generation !== undefined && generation !== getRequestScope().generation) return Promise.reject(new CanceledError('工作空间已切换'))
    if (error.response?.status === 401 && !String(error.config?.url || '').startsWith('/auth/')) {
      setAuthToken(null)
      window.dispatchEvent(new CustomEvent('coworker-auth-expired'))
    }
    return Promise.reject(error)
  }
)

export const authApi = {
  login: (username: string, password: string) =>
    api.post<AuthResult>('/auth/login', { username, password }).then(r => {
      setAuthToken(r.data.token)
      return r.data
    }),
  register: (data: { username: string; password: string; name?: string; email?: string }) =>
    api.post<AuthResult>('/auth/register', data).then(r => {
      setAuthToken(r.data.token)
      return r.data
    }),
  me: () => api.get<{ account: Account }>('/auth/me').then(r => r.data.account),
  changePassword: (currentPassword: string, newPassword: string) => api.post('/auth/password/change', { currentPassword, newPassword }).then(r => r.data),
  deactivate: (currentPassword: string) => api.post('/auth/account/deactivate', { currentPassword }).then(r => r.data),
  revokeSessions: () => api.post('/auth/sessions/revoke').then(r => r.data),
  forgotPassword: (username: string) => api.post<{ message?: string }>('/auth/password/forgot', { username }).then(r => r.data),
  resetPassword: (token: string, newPassword: string) => api.post('/auth/password/reset', { token, newPassword }).then(r => r.data),
  logout: () => api.post('/auth/logout').finally(() => setAuthToken(null)),
}

export const workspaceApi = {
  list: () => api.get<ProductWorkspace[]>('/workspaces').then(r => r.data),
  create: (name: string, requestId: string = crypto.randomUUID()) => api.post<ProductWorkspace>('/workspaces', { name, requestId }).then(r => r.data),
  archive: (id: string) => api.delete(`/workspaces/${id}`).then(r => r.data),
  members: (id: string) => api.get<WorkspaceMember[]>(`/workspaces/${id}/members`).then(r => r.data),
  addMember: (id: string, username: string, role: WorkspaceRole) => api.post<WorkspaceMember>(`/workspaces/${id}/members`, { username, role }).then(r => r.data),
  updateMember: (id: string, accountId: string, role: WorkspaceRole) => api.patch(`/workspaces/${id}/members/${accountId}`, { role }).then(r => r.data),
  removeMember: (id: string, accountId: string) => api.delete(`/workspaces/${id}/members/${accountId}`).then(r => r.data),
}

export const accountApi = {
  // Node ownership is limited to members of the current product workspace.
  getAll: () => workspaceApi.members(getRequestScope().workspaceId).then(rows => rows.map(row => ({ ...row.account, id: row.accountId, name: row.name || row.account?.name || row.username || row.accountId, username: row.username || row.account?.username, createdAt: row.createdAt || '' }) as Account)),
}

export const nodeApi = {
  getAll: () => api.get<AINode[]>('/nodes').then(r => r.data),
  get: (id: string) => api.get<AINode>(`/nodes/${id}`).then(r => r.data),
  create: (data: { name: string; type?: string; integrationProvider?: string; prompt?: string; positionX?: number; positionY?: number }) =>
    api.post<AINode>('/nodes', data).then(r => r.data),
  update: (id: string, data: Partial<AINode>, expectedRevision?: number) =>
    api.put<AINode>(`/nodes/${id}`, data, expectedRevision === undefined ? undefined : { headers: { 'If-Match': `"${expectedRevision}"` } }).then(r => r.data),
  delete: (id: string, expectedRevision?: number) => api.delete(`/nodes/${id}`, expectedRevision === undefined ? undefined : { headers: { 'If-Match': `"${expectedRevision}"` } }).then(r => r.data),
  stop: (id: string) => api.post(`/nodes/${id}/stop`).then(r => r.data),
  trigger: (id: string) => api.post(`/nodes/${id}/trigger`).then(r => r.data),
  getMessages: (id: string, signal?: AbortSignal) => api.get<Message[]>(`/nodes/${id}/messages`, { signal, timeout: 15_000 }).then(r => r.data),
  sendMessage: (id: string, content: string, attachFiles?: string[], taskId?: string, fromNodeId?: string, taskOptions?: TaskOptions) =>
    api.post<Message>(`/nodes/${id}/messages`, { content, attachFiles, taskId, fromNodeId, taskOptions }).then(r => r.data),
  getContext: (id: string, runId?: string) => api.get<any>(`/nodes/${id}/context`, { params: runId ? { runId } : undefined }).then(r => r.data),
  getArtifacts: (id: string) => api.get<Artifact[]>(`/nodes/${id}/artifacts`).then(r => r.data),
  getMemory: (id: string, signal?: AbortSignal) => api.get<NodeMemory>(`/nodes/${id}/memory`, { signal, timeout: 15_000 }).then(r => r.data),
  getWorkflow: (id: string, signal?: AbortSignal) => api.get<NodeWorkflow>(`/nodes/${id}/workflow`, { signal, timeout: 15_000 }).then(r => r.data),
}

export const runtimeApi = {
  instructions: (id: string) => api.get<InstructionView>(`/runtime/tasks/${id}/instructions`).then(r => r.data),
  reviseInstructions: (id: string, body: { expectedRevision: number; instruction: string; reason: string; options: TaskOptions }) => api.put<InstructionView>(`/runtime/tasks/${id}/instructions`, body).then(r => r.data),
  stopTask: (id: string) => api.post(`/runtime/tasks/${id}/stop`).then(r => r.data),
  usage: () => api.get<{ storageBytes: number; model: Array<{ reserved_model_tokens: number; completed_model_tokens: number }> }>('/runtime/usage').then(r => r.data),
}

export const edgeApi = {
  getAll: () => api.get<AIEdge[]>('/edges').then(r => r.data),
  create: (sourceNodeId: string, targetNodeId: string, handles?: { sh?: string; th?: string }) =>
    api.post<AIEdge>('/edges', { sourceNodeId, targetNodeId, sourceHandle: handles?.sh, targetHandle: handles?.th }).then(r => r.data),
  delete: (id: string) => api.delete(`/edges/${id}`).then(r => r.data),
  getMessages: (id: string) => api.get<Message[]>(`/edges/${id}/messages`).then(r => r.data),
}

export const messageApi = {
  approvals: (params: { before?: string; nodeId?: string; limit?: number } = {}) =>
    api.get<MessagePage>('/messages/approvals', { params, timeout: 15_000 }).then(r => r.data),
  getAll: () => api.get<Message[]>('/messages').then(r => r.data),
  page: (params: { before?: string; q?: string; nodeId?: string; limit?: number } = {}, signal?: AbortSignal) =>
    api.get<MessagePage>('/messages/page', { params, timeout: 15_000, signal }).then(r => r.data),
  approve: (id: string) => api.post(`/messages/${id}/approve`).then(r => r.data),
  reject: (id: string, reason?: string) =>
    api.post(`/messages/${id}/reject`, { reason }).then(r => r.data),
}

export const xiaohongshuApi = {
  status: (nodeId: string, refresh = false) =>
    api.get<XiaohongshuConnectionStatus>(`/integrations/xiaohongshu/${nodeId}/status`, { params: { refresh } }).then(r => r.data),
  loginQrCode: (nodeId: string) =>
    api.post<XiaohongshuConnectionStatus>(`/integrations/xiaohongshu/${nodeId}/login/qrcode`).then(r => r.data),
  resetLogin: (nodeId: string) =>
    api.post<XiaohongshuConnectionStatus>(`/integrations/xiaohongshu/${nodeId}/login/reset`).then(r => r.data),
  search: (nodeId: string, keyword: string, refresh = false, signal?: AbortSignal) =>
    api.get<XiaohongshuSearchResponse>(`/integrations/xiaohongshu/${nodeId}/search`, { params: { keyword, refresh }, timeout: 15_000, signal }).then(r => r.data),
  getNote: (nodeId: string, noteRef: string, refresh = false, signal?: AbortSignal) =>
    api.get<XiaohongshuNoteResponse>(`/integrations/xiaohongshu/${nodeId}/notes/${encodeURIComponent(noteRef)}`, { params: { refresh }, timeout: 15_000, signal }).then(r => r.data),
  profile: (nodeId: string, refresh = false, signal?: AbortSignal) =>
    api.get<XiaohongshuProfile>(`/integrations/xiaohongshu/${nodeId}/profile`, { params: { refresh }, timeout: 15_000, signal }).then(r => r.data),
  capabilities: (nodeId: string) => api.get<XiaohongshuCapabilities>(`/integrations/xiaohongshu/${nodeId}/capabilities`).then(r => r.data),
  comments: (nodeId: string, noteRef: string, refresh = false, signal?: AbortSignal) => api.get<XiaohongshuNoteResponse>(`/integrations/xiaohongshu/${nodeId}/notes/${encodeURIComponent(noteRef)}/comments`, { params: { refresh }, timeout: 15_000, signal }).then(r => r.data),
  reviseDraft: (id: string, data: { version: number; confirmAccount: boolean; title: string; content: string; tags: string[]; visibility: PublicationDraft['visibility']; originalContent: boolean; scheduleAt?: string | null; scheduleTimezone?: string; imageRefs?: string[] }) => api.patch<PublicationDraft>(`/integrations/xiaohongshu/drafts/${id}`, data).then(r => r.data),
  cancelDraft: (id: string, reason: string) => api.post(`/integrations/xiaohongshu/drafts/${id}/cancel`, { reason }).then(r => r.data),
  reconcileDraft: (id: string, published: boolean, noteUrl: string, reason: string) => api.post(`/integrations/xiaohongshu/drafts/${id}/reconcile`, { published, noteUrl, reason }).then(r => r.data),
  reviseReply: (id: string, version: number, content: string, confirmAccount: boolean) => api.patch(`/integrations/xiaohongshu/reply-drafts/${id}`, { version, content, confirmAccount }).then(r => r.data),
  reconcileReply: (id: string, sent: boolean, reason: string) => api.post(`/integrations/xiaohongshu/reply-drafts/${id}/reconcile`, { sent, reason }).then(r => r.data),
  notifications: (nodeId: string) =>
    api.get<Record<string, unknown>>(`/integrations/xiaohongshu/${nodeId}/notifications`).then(r => r.data),
  drafts: (nodeId: string, signal?: AbortSignal) =>
    api.get<PublicationDraft[]>(`/integrations/xiaohongshu/${nodeId}/drafts`, { signal }).then(r => r.data),
  draftPage: (nodeId: string, before?: string, status = 'ALL', signal?: AbortSignal) =>
    api.get<XiaohongshuDraftPage<PublicationDraft>>(`/integrations/xiaohongshu/${nodeId}/drafts/page`, { params: { limit: 20, before, status }, signal }).then(r => r.data),
  replyPage: (nodeId: string, before?: string, status = 'ALL', signal?: AbortSignal) =>
    api.get<XiaohongshuDraftPage<XiaohongshuReplyDraft>>(`/integrations/xiaohongshu/${nodeId}/reply-drafts/page`, { params: { limit: 20, before, status }, signal }).then(r => r.data),
  rejectDraft: (draftId: string, reason: string) =>
    api.post<PublicationDraft>(`/integrations/xiaohongshu/drafts/${draftId}/reject`, { reason }).then(r => r.data),
  approveAndPublish: (draftId: string) =>
    api.post<PublicationDraft>(`/integrations/xiaohongshu/drafts/${draftId}/approve-and-publish`).then(r => r.data),
  replyDrafts: (nodeId: string, signal?: AbortSignal) =>
    api.get<XiaohongshuReplyDraft[]>(`/integrations/xiaohongshu/${nodeId}/reply-drafts`, { signal }).then(r => r.data),
  rejectReply: (draftId: string, reason: string) =>
    api.post<XiaohongshuReplyDraft>(`/integrations/xiaohongshu/reply-drafts/${draftId}/reject`, { reason }).then(r => r.data),
  approveReply: (draftId: string) =>
    api.post<XiaohongshuReplyDraft>(`/integrations/xiaohongshu/reply-drafts/${draftId}/approve-and-send`).then(r => r.data),
}

export const humanRequestApi = {
  list: (humanNodeId: string) =>
    api.get<HumanRequest[]>('/human-requests', { params: { humanNodeId } }).then(r => r.data),
  respond: (requestId: string, humanNodeId: string, data: {
    content?: string
    credentialRef?: string
    files?: File[]
  }) => {
    const form = new FormData()
    form.append('humanNodeId', humanNodeId)
    if (data.content) form.append('content', data.content)
    if (data.credentialRef) form.append('credentialRef', data.credentialRef)
    data.files?.forEach(file => form.append('files', file))
    return api.post<HumanRequest>(`/human-requests/${requestId}/respond`, form).then(r => r.data)
  },
}

export const canvasApi = {
  plan: (description: string, expectedRevision: number) => api.post<{summary:string;operations:unknown[];warnings:string[];expectedRevision:number}>('/canvas/plan', { description }, { headers: { 'If-Match': `"${expectedRevision}"` } }).then(r => r.data),
  apply: (plan: {operations:unknown[];expectedRevision:number}) => api.post<CanvasGenerationResult>('/canvas/apply', { operations: plan.operations }, { headers: { 'If-Match': `"${plan.expectedRevision}"` } }).then(r => r.data),
  autoCreate: (description: string, files?: File[], requestId?: string, expectedRevision?: number) => {
    const config = expectedRevision === undefined ? undefined : { headers: { 'If-Match': `"${expectedRevision}"` } }
    if (files && files.length > 0) {
      const form = new FormData()
      form.append('description', description)
      if (requestId) form.append('requestId', requestId)
      files.forEach(file => form.append('files', file))
      return api.post<CanvasGenerationResult>('/canvas/auto-create', form, config).then(r => r.data)
    }
    return api.post<CanvasGenerationResult>('/canvas/auto-create', { description, requestId }, config).then(r => r.data)
  },
}

export const artifactApi = {
  versions: (nodeId: string, artifactId: string) => api.get<Array<{version:number;file_size:number;created_at:string}>>(`/nodes/${nodeId}/artifacts/${artifactId}/versions`).then(r => r.data),
  downloadPreview: (path: string) => {
    if (!/^\/api\/integrations\/xiaohongshu\/drafts\/[A-Za-z0-9-]+\/assets\/[A-Za-z0-9-]+$/.test(path)) return Promise.reject(new Error('无效的审核图片地址'))
    return api.get(path.slice('/api'.length), { responseType: 'blob' }).then(r => r.data as Blob)
  },
  getContent: (nodeId: string, artifactId: string, version?: number) =>
    api.get<string>(`/nodes/${nodeId}/artifacts/${artifactId}/content`, { params: { version } }).then(r => r.data),
  downloadDocx: (nodeId: string, artifactId: string, version?: number) =>
    api.get(`/nodes/${nodeId}/artifacts/${artifactId}/docx`, { params: { version }, responseType: 'blob' }).then(r => r.data as Blob),
  downloadBinary: (nodeId: string, artifactId: string, version?: number) =>
    api.get(`/nodes/${nodeId}/artifacts/${artifactId}/download`, { params: { version }, responseType: 'blob' }).then(r => r.data as Blob),
  previewDocx: (nodeId: string, artifactId: string, version?: number) =>
    api.get<DocxPreview>(`/nodes/${nodeId}/artifacts/${artifactId}/preview`, { params: { version } }).then(r => r.data),
  upload: (nodeId: string, file: File, sourceNodeId?: string) => {
    const form = new FormData()
    form.append('file', file)
    if (sourceNodeId) form.append('sourceNodeId', sourceNodeId)
    return api.post<Artifact>(`/nodes/${nodeId}/artifacts/upload`, form).then(r => r.data)
  },
  delete: (nodeId: string, artifactId: string) =>
    api.delete(`/nodes/${nodeId}/artifacts/${artifactId}`).then(r => r.data),
}
