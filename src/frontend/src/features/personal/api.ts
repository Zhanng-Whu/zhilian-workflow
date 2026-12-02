import type { ContentBlock, FriendRequest, HomeData, Invitation, Notification, PersonalAsset, PersonalPage, Profile, PublishedPage, Todo, UserCard, Visibility } from './types'

// Global identity requests intentionally have no organization header or organization cancellation token.
export class PersonalApiError extends Error { constructor(message: string, public status: number) { super(message) } }
const token = () => localStorage.getItem('coworker_auth_token')
async function request<T>(path: string, options: RequestInit = {}, binary = false): Promise<T> {
  if (!path.startsWith('/api/')) throw new Error('仅允许同源个人 API')
  const atDispatch = token()
  const headers = new Headers(options.headers)
  if (atDispatch) headers.set('Authorization', `Bearer ${atDispatch}`)
  if (options.body && !(options.body instanceof FormData)) headers.set('Content-Type', 'application/json')
  const response = await fetch(path, { ...options, headers, credentials: 'omit' })
  const value = binary && response.ok ? await response.blob() : await response.text()
  if (token() !== atDispatch) throw new PersonalApiError('登录会话已更换', 499)
  if (!response.ok) {
    let message = '请求失败，请重试'
    try { const data = JSON.parse(value as string); message = data.error || data.message || message } catch { /* No raw HTML error output. */ }
    if (response.status === 401 && !path.startsWith('/api/public/')) window.dispatchEvent(new CustomEvent('coworker-auth-expired'))
    throw new PersonalApiError(message, response.status)
  }
  return (binary ? value : value ? JSON.parse(value as string) : undefined) as T
}
const json = (method: string, value?: unknown): RequestInit => ({ method, body: value === undefined ? undefined : JSON.stringify(value) })
const id = encodeURIComponent
export const personalApi = {
  createOrganization: (name: string, requestId: string) => request<{ id: string }>('/api/workspaces', json('POST', { name, requestId })),
  restoreOrganization: (organizationId: string, password: string) => request('/api/auth/reauthenticate', json('POST', { password })).then(() => request(`/api/workspaces/${id(organizationId)}/restore`, json('POST'))),
  home: () => request<HomeData>('/api/personal/home'),
  todos: () => request<{ items: Todo[]; unavailableOrganizations: string[]; truncated: boolean }>('/api/personal/todos'),
  profile: () => request<Profile>('/api/personal/profile'),
  saveProfile: (profile: Profile) => request<Profile>('/api/personal/profile', json('PATCH', { ...profile, ifMatch: profile.version })),
  search: (username: string) => request<UserCard[]>(`/api/personal/users?username=${id(username)}`),
  user: (accountId: string) => request<Profile>(`/api/personal/users/${id(accountId)}`),
  userPages: (accountId: string) => request<{ slug: string; title: string }[]>(`/api/personal/users/${id(accountId)}/pages`),
  friends: () => request<UserCard[]>('/api/personal/friends'),
  requests: () => request<FriendRequest[]>('/api/personal/friend-requests'),
  sendRequest: (accountId: string) => request<FriendRequest>('/api/personal/friend-requests', json('POST', { accountId })),
  actRequest: (requestId: string, action: 'accept' | 'decline' | 'revoke') => request<FriendRequest>(`/api/personal/friend-requests/${id(requestId)}/${action}`, json('POST')),
  removeFriend: (accountId: string) => request<void>(`/api/personal/friends/${id(accountId)}`, json('DELETE')),
  blocks: () => request<UserCard[]>('/api/personal/blocks'),
  block: (accountId: string) => request<void>(`/api/personal/blocks/${id(accountId)}`, json('PUT')),
  unblock: (accountId: string) => request<void>(`/api/personal/blocks/${id(accountId)}`, json('DELETE')),
  notifications: () => request<Notification[]>('/api/personal/notifications'),
  read: (notificationId: string) => request<void>(`/api/personal/notifications/${id(notificationId)}/read`, json('POST')),
  invitations: () => request<Invitation[]>('/api/workspace-invitations?status=PENDING'),
  actInvitation: (invitationId: string, action: 'accept' | 'decline') => request<unknown>(`/api/workspace-invitations/${id(invitationId)}/${action}`, json('POST')),
  pages: () => request<PersonalPage[]>('/api/pages'),
  page: (pageId: string) => request<PersonalPage>(`/api/pages/${id(pageId)}`),
  createPage: (title: string, slug: string, requestId: string) => request<PersonalPage>('/api/pages', json('POST', { title, slug, requestId })),
  savePage: (page: PersonalPage) => request<PersonalPage>(`/api/pages/${id(page.id)}`, json('PUT', { title: page.title, visibility: page.visibility, blocks: page.blocks || [], ifMatch: page.version })),
  pageAction: (page: PersonalPage, action: 'publish' | 'withdraw' | 'archive' | 'restore' | 'delete') => request<PersonalPage>(`/api/pages/${id(page.id)}/${action}`, json('POST', { ifMatch: page.version })),
  publicPage: (slug: string) => request<PublishedPage>(`/api/public/pages/${id(slug)}`),
  upload: (file: File) => { const body = new FormData(); body.append('file', file); return request<PersonalAsset>('/api/personal/assets', { method: 'POST', body }) },
  image: (path: string) => request<Blob>(path, {}, true),
}
export const visibilityLabels: Record<Visibility, string> = { SELF: '仅自己', FRIENDS: '好友可见', PUBLIC: '公开' }
export const errorText = (error: unknown) => error instanceof Error ? error.message : '操作失败，请重试'
export const emptyBlock = (type: ContentBlock['type']): ContentBlock => type === 'TEXT' ? { type, text: '' } : type === 'IMAGE' ? { type, assetId: '', alt: '' } : type === 'LINK' ? { type, label: '', url: '' } : { type, title: '', text: '' }
