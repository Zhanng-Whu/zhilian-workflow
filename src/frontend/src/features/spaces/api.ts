import { api } from '../../shared/api/client'
import type { ProductWorkspace, WorkspaceMember, WorkspaceRole } from '../../shared/types'
export interface OrganizationInvitation { id:string; workspaceId:string; workspaceName:string; inviterAccountId:string; inviterName:string; targetAccountId:string; targetName:string; role:WorkspaceRole; capabilities:string[]; status:string; createdAt:string; expiresAt:string; respondedAt?:string }
export interface AuditEntry { id:string; action:string; actorAccountId?:string; targetId?:string; createdAt:string; details:Record<string,unknown> }
export interface DeviceSession { id:string; deviceName?:string; userAgent?:string; remoteAddress?:string; createdAt:string; lastSeenAt:string; expiresAt:string; revoked:boolean; current:boolean }
export interface RecoveryAccount { id:string; username:string; name:string; enabled:boolean; disabledAt?:string; restoredAt?:string }
export const organizationApi = {
  update:(id:string,body:{name:string;description:string;iconUrl:string})=>api.patch<ProductWorkspace>(`/workspaces/${id}`,body).then(r=>r.data),
  members:(id:string)=>api.get<WorkspaceMember[]>(`/workspaces/${id}/members`).then(r=>r.data),
  updateMember:(id:string,accountId:string,role:WorkspaceRole,capabilities:string[])=>api.patch<WorkspaceMember>(`/workspaces/${id}/members/${accountId}`,{role,capabilities}).then(r=>r.data),
  removeMember:(id:string,accountId:string)=>api.delete(`/workspaces/${id}/members/${accountId}`),
  invite:(id:string,username:string,role:WorkspaceRole,requestId:string)=>api.post<OrganizationInvitation>(`/workspaces/${id}/invitations`,{username,role,requestId}).then(r=>r.data),
  invitations:(id:string)=>api.get<OrganizationInvitation[]>(`/workspaces/${id}/invitations`).then(r=>r.data),
  revokeInvitation:(id:string,invId:string)=>api.post(`/workspaces/${id}/invitations/${invId}/revoke`),
  audit:(id:string)=>api.get<AuditEntry[]>(`/workspaces/${id}/audit`).then(r=>r.data),
  archive:(id:string)=>api.delete(`/workspaces/${id}`),
}
export const accountSecurityApi = {
  sessions:()=>api.get<DeviceSession[]>('/auth/sessions').then(r=>r.data),
  revoke:(id:string)=>api.delete<{currentSessionRevoked:boolean}>(`/auth/sessions/${id}`).then(r=>r.data),
  reauthenticate:(password:string)=>api.post('/auth/reauthenticate',{password}),
  recoveryAccount:(username:string)=>api.get<RecoveryAccount[]>('/admin/accounts',{params:{username}}).then(r=>r.data),
  restore:(id:string,reason:string)=>api.post(`/admin/accounts/${id}/restore`,{reason}),
  issueReset:(id:string)=>api.post<{token:string;expiresAt:string}>(`/admin/accounts/${id}/password-reset`).then(r=>r.data),
  audit:()=>api.get<AuditEntry[]>('/auth/audit').then(r=>r.data),
}
export const identityError = (e:unknown) => {
  const error=e as {response?:{data?:{error?:string;message?:string}},message?:string}
  return error.response?.data?.error || error.response?.data?.message || error.message || '操作失败，请重试'
}
export const displayTime=(value?:string)=>value?new Date(value).toLocaleString():'—'
export const auditLabel=(action:string)=>({
  'organization.created':'创建组织','organization.updated':'更新组织资料','organization.archived':'归档组织','organization.restored':'恢复组织','organization.legacy.claimed':'认领历史组织',
  'member.permissions.changed':'修改成员角色或权限','member.removed':'移除成员','invitation.created':'发送邀请','invitation.accepted':'接受邀请','invitation.declined':'拒绝邀请','invitation.expired':'邀请过期','invitation.revoked':'撤销邀请',
  'password.changed':'修改密码','password.reset.issued':'签发密码重置凭证','password.reset.used':'完成密码重置','sessions.revoked':'撤销所有设备','session.revoked':'撤销设备会话','session.reauthenticated':'再次验证密码','account.deactivated':'停用账户','account.deactivated.by.administrator':'管理员停用账户','account.restored':'管理员恢复账户',
  INTEGRATION_LOGIN_RESET:'重置外部连接登录',TASK_STOPPED:'停止任务',PUBLICATION_APPROVED:'批准发布稿',PUBLICATION_REJECTED:'驳回发布稿',PUBLICATION_RECONCILED:'核对发布结果',REPLY_APPROVED:'批准评论回复',REPLY_REJECTED:'驳回评论回复',REPLY_RECONCILED:'核对评论回复结果',
} as Record<string,string>)[action]||'其他操作记录'
