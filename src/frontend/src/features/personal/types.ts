export interface PersonalAccount { id: string; name: string; username?: string; email?: string; createdAt: string }
export type Visibility = 'SELF' | 'FRIENDS' | 'PUBLIC'
export interface Profile { id: string; name: string; username?: string; email?: string; bio: string; contact: string; avatarAssetId?: string | null; avatarUrl?: string | null; profileVisibility: Visibility; contactVisibility: Visibility; version: number; isFriend?: boolean }
export interface UserCard { id: string; name: string; username?: string }
export interface Organization { id: string; boardId: string; name: string; status: string; description?: string; role: string; createdByAccountId?: string; creationSource: string; memberCount: number; createdAt: string }
export interface HomeData { profile: Profile; statistics: Record<string, number>; organizations: Organization[] }
export interface FriendRequest { id: string; direction: 'INCOMING' | 'OUTGOING'; status: string; user: UserCard; createdAt: string; expiresAt: string }
export interface Invitation { id: string; workspaceId: string; workspaceName: string; inviterName: string; role: string; status: string; expiresAt: string }
export interface Notification { id: string; type: string; resourceId?: string; text: string; readAt?: string; createdAt: string }
export interface Todo { id: string; kind: string; title: string; status: string; nodeId: string; workspaceId: string; workspaceName: string; createdAt: string }
export type ContentBlock = { type: 'TEXT'; text: string } | { type: 'IMAGE'; assetId: string; alt: string } | { type: 'LINK'; label: string; url: string } | { type: 'WORK'; title: string; text: string; url?: string; assetId?: string }
export interface PersonalPage { id: string; slug: string; title: string; visibility: Visibility; status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED'; version: number; publishedVersion?: number | null; blocks?: ContentBlock[]; url: string; createdAt: string; updatedAt: string }
export interface PublishedPage { slug: string; title: string; blocks: ContentBlock[]; publishedVersion: number; publishedAt: string }
export interface PersonalAsset { id: string; mediaType: string; size: number; url: string }
