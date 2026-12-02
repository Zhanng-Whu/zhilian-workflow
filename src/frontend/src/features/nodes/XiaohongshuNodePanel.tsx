import { useCallback, useLayoutEffect, useEffect, useMemo, useRef, useState } from 'react'
import { artifactApi, nodeApi, xiaohongshuApi } from '../../shared/api/client'
import { useOrganizationCapabilities } from '../../shared/auth/OrganizationCapabilitiesContext'
import { useReauthentication } from '../../shared/auth/Reauthentication'
import { getRequestScope } from '../../shared/api/scope'
import { clearXhsCache, isSyncing, readXhsCache, useXhsQuery, writeXhsCache, xhsNodeCacheKey } from './xiaohongshuCache'
import type { AINode, IntegrationAuthStatus, PublicationDraft, XiaohongshuAccountNote, XiaohongshuCapabilities, XiaohongshuConnectionStatus, XiaohongshuProfile, XiaohongshuReplyDraft, XiaohongshuSearchResult, XiaohongshuSyncMetadata, DraftHistoryEntry } from '../../shared/types'

import { createXhsStatusMonitor, xhsLoginPresentation } from './xiaohongshuStatus'
import XhsImageGallery from './XhsImageGallery'
import { useXhsDrafts } from './useXhsDrafts'
import { xhsImageUrl } from './xiaohongshuMedia'
import { useXhsContentTiming } from './xiaohongshuTiming'

type PanelTab = 'account' | 'search' | 'notes' | 'review' | 'notifications'
type OpenableNote = Pick<XiaohongshuSearchResult, 'noteRef' | 'title'> & Partial<Pick<XiaohongshuSearchResult, 'author' | 'coverUrl' | 'likedCount'>>

export default function XiaohongshuNodePanel({ node, onNodeDelete }: { node: AINode; onNodeDelete: (nodeId: string) => void }) {
  const { can } = useOrganizationCapabilities()
  const reauthenticate = useReauthentication()
  const resultsRef = useRef<HTMLDivElement>(null)
  const noteRef = useRef<HTMLDivElement>(null)
  const scrollRef = useRef<HTMLDivElement>(null)
  const nodeKey = useMemo(() => xhsNodeCacheKey(node.id), [node.id])
  const [status, setStatus] = useState<XiaohongshuConnectionStatus | null>(() => readXhsCache(`${nodeKey}status`))
  const [tab, setTab] = useState<PanelTab>(() => readXhsCache<PanelTab>(`${nodeKey}tab`) || 'account')
  const [keyword, setKeyword] = useState(() => readXhsCache<string>(`${nodeKey}keyword`) || '')
  const [searchKeyword, setSearchKeyword] = useState(keyword)
  const [openedNote, setOpenedNote] = useState<OpenableNote | null>(null)
  const [loading, setLoading] = useState(!status)
  const [profileRequested, setProfileRequested] = useState(false)
  const [error, setError] = useState('')
  const [connectionError, setConnectionError] = useState('')
  const [capabilities, setCapabilities] = useState<XiaohongshuCapabilities | null>(null)
  const mounted = useRef(false)
  const statusRef = useRef(status)
  const statusMonitor = useRef<ReturnType<typeof createXhsStatusMonitor>>()
  const loginPresentation = xhsLoginPresentation(status, connectionError)
  const connectionIdentity = `${status?.connectionId || 'pending'}:${status?.accountGeneration || 0}`
  const identityRef = useRef(connectionIdentity)
  const identityKey = `${nodeKey}${connectionIdentity}:`
  const authenticated = status?.authStatus === 'AUTHENTICATED'

  const acceptStatus = useCallback((next: XiaohongshuConnectionStatus) => {
    if (!mounted.current) return
    const identity = `${next.connectionId || 'pending'}:${next.accountGeneration || 0}`
    if (identityRef.current !== identity) {
      clearXhsCache(nodeKey); setProfileRequested(false); setOpenedNote(null); setCapabilities(null); setKeyword(''); setSearchKeyword('')
      identityRef.current = identity
    }
    if (next.authStatus !== 'AUTHENTICATED') setOpenedNote(null)
    const accepted = next.authStatus === 'QR_PENDING' ? { ...next, qrCodeDataUrl: next.qrCodeDataUrl || statusRef.current?.qrCodeDataUrl } : next
    setConnectionError('')
    statusRef.current = accepted
    writeXhsCache(`${nodeKey}status`, accepted)
    setStatus(accepted)
  }, [nodeKey])

  const handleApiError = useCallback((exception: any, fallback: string) => {
    if (!mounted.current || exception.code === 'ERR_CANCELED') return
    const response = exception.response?.data
    const message = response?.error || fallback
    const authStatus = (response?.authStatus || (/未登录|登录.*过期|重新扫码登录/.test(message) ? 'EXPIRED' : undefined)) as IntegrationAuthStatus | undefined
    if (authStatus && authStatus !== 'AUTHENTICATED') { clearXhsCache(nodeKey); setTab('account'); setOpenedNote(null); setStatus(current => ({ nodeId: node.id, provider: 'XIAOHONGSHU', ...current, authStatus, lastError: message })) }
    setError(message)
  }, [node.id, nodeKey])

  useEffect(() => {
    mounted.current = true
    const snapshot = getRequestScope()
    const monitor = createXhsStatusMonitor({
      read: () => xiaohongshuApi.status(node.id),
      apply: acceptStatus,
      error: (exception: any) => { if (mounted.current && exception?.code !== 'ERR_CANCELED') setConnectionError(exception?.response?.data?.error || '无法确认小红书连接状态，请稍后重试') },
      settled: () => { if (mounted.current) setLoading(false) },
      signal: snapshot.signal, events: window, visibility: document, visible: () => !document.hidden,
    })
    statusMonitor.current = monitor
    return () => { monitor.stop(); statusMonitor.current = undefined; mounted.current = false }
  }, [acceptStatus, handleApiError, node.id])

  useEffect(() => { writeXhsCache(`${nodeKey}tab`, tab) }, [nodeKey, tab])
  useEffect(() => { writeXhsCache(`${nodeKey}keyword`, searchKeyword) }, [nodeKey, searchKeyword])

  const connectionAction = async (action: 'qrcode' | 'refresh' | 'reset') => {
    if (action === 'reset' && !confirm('重新登录将清除本节点小红书连接的登录信息。旧账号待发布稿须重新确认目标账号并审核，确定继续？')) return
    setLoading(true); setError('')
    await statusMonitor.current?.runAction(async () => {
      if (action === 'reset') await reauthenticate()
      return action === 'qrcode' ? xiaohongshuApi.loginQrCode(node.id) : action === 'reset' ? xiaohongshuApi.resetLogin(node.id) : xiaohongshuApi.status(node.id, true)
    })
  }

  const fetchProfile = useCallback((refresh: boolean, signal?: AbortSignal) => xiaohongshuApi.profile(node.id, refresh, signal), [node.id])
  const profileQuery = useXhsQuery(authenticated && (tab === 'notes' || tab === 'account' && profileRequested) ? `${identityKey}profile` : null, node.id, fetchProfile, { active: !openedNote, cacheType: 'PROFILE' })
  const visibleProfile = profileQuery.data || readXhsCache<XiaohongshuProfile>(`${identityKey}profile`)
  const refreshProfile = () => { setProfileRequested(true); profileQuery.refresh() }
  const fetchSearch = useCallback((refresh: boolean, signal?: AbortSignal) => xiaohongshuApi.search(node.id, searchKeyword, refresh, signal), [node.id, searchKeyword])
  const searchQuery = useXhsQuery(authenticated && searchKeyword ? `${identityKey}search:${searchKeyword}` : null, node.id, fetchSearch, { active: tab === 'search' && !openedNote, cacheType: 'SEARCH' })
  const fetchNote = useCallback((refresh: boolean, signal?: AbortSignal) => xiaohongshuApi.getNote(node.id, openedNote!.noteRef, refresh, signal), [node.id, openedNote?.noteRef])
  const noteQuery = useXhsQuery(authenticated && openedNote ? `${identityKey}note:${openedNote.noteRef}` : null, node.id, fetchNote, { cacheType: 'NOTE_DETAIL' })

  const measureSearch = useXhsContentTiming(resultsRef, searchKeyword, !!searchQuery.data?.lastSyncedAt, searchQuery.data)
  const measureNote = useXhsContentTiming(noteRef, openedNote?.noteRef || '', !!noteQuery.data?.lastSyncedAt && noteQuery.data?.data != null, noteQuery.data)
  const openNote = (note: OpenableNote) => { measureNote('open-note', note.noteRef); setOpenedNote(note) }
  useEffect(() => { if (authenticated && tab === 'search' && searchKeyword) measureSearch('reopen-search', searchKeyword) }, [authenticated, tab])
  useLayoutEffect(() => { if (scrollRef.current) scrollRef.current.scrollTop = readXhsCache<number>(`${identityKey}scroll:${tab}:${searchKeyword}`) || 0 }, [identityKey, tab, searchKeyword])

  const review = useXhsDrafts(node.id, identityKey, authenticated, tab === 'review')
  const { drafts, replyDrafts, loading: draftsLoading, error: draftsError, refresh: loadDrafts } = review
  useEffect(() => {
    if (!authenticated) return
    let active = true
    xiaohongshuApi.capabilities(node.id).then(next => { if (active) setCapabilities(next) }).catch(() => { if (active) setCapabilities(null) })
    return () => { active = false }
  }, [authenticated, connectionIdentity, node.id])

  const reviewCount = review.pendingCount
  const accountName = visibleProfile?.userBasicInfo?.nickname || status?.accountName || node.name

  if (loading && !status) return <div className="xhs-panel-state">正在连接小红书服务…</div>
  if (!authenticated) return <div className="xhs-panel xhs-login-panel">
    <div className="xhs-brand"><span>小</span><div><strong>{node.name}</strong><small>本节点独立账号连接</small></div></div>
    <div className="xhs-login-box">{status?.qrCodeDataUrl ? <img src={status.qrCodeDataUrl} alt="小红书登录二维码" /> : <div className="xhs-qr-placeholder">{loading || isSyncing(status?.syncStatus) ? '正在确认连接' : loginPresentation.uncertain ? '连接待恢复' : '二维码不可用'}</div>}<strong>{loginPresentation.title}</strong><small>{loginPresentation.detail}</small><div className="xhs-login-actions">{!loginPresentation.uncertain && <button onClick={() => connectionAction(status?.authStatus === 'EXPIRED' ? 'reset' : 'qrcode')} disabled={loading || !can('integration.manage')}>{status?.authStatus === 'EXPIRED' ? '重新登录' : '获取登录二维码'}</button>}<button onClick={() => connectionAction('refresh')} disabled={loading}>刷新状态</button></div></div>
    {(error || connectionError || status?.lastError) && <div className="xhs-error" role="alert">{error || connectionError || status?.lastError}</div>}
    <SyncState metadata={status} loading={loading} />
    <button disabled={!can('board.edit')} className="xhs-delete" onClick={() => { if (confirm(`确定删除“${node.name}”吗？`)) nodeApi.delete(node.id).then(() => onNodeDelete(node.id)).catch(exception => handleApiError(exception, '删除节点失败')) }}>删除节点</button>
  </div>

  return <div className="xhs-panel">
    <div className="xhs-account-strip"><span>小</span><div><strong>{accountName}</strong><small><i /> {loginPresentation.authenticatedLabel}{status?.accountId ? ` · ${status.accountId}` : ''}</small></div></div>
    <nav className="xhs-tabs"><button data-active={tab === 'account'} onClick={() => setTab('account')}>账号</button><button data-active={tab === 'notes'} onClick={() => setTab('notes')}>笔记</button><button data-active={tab === 'search'} onClick={() => setTab('search')}>搜索</button><button data-active={tab === 'notifications'} onClick={() => setTab('notifications')}>提及</button><button data-active={tab === 'review'} onClick={() => { setTab('review'); void loadDrafts() }}>待发布{reviewCount > 0 && <b>{reviewCount}</b>}</button></nav>
    {(error || connectionError || status?.lastError) && <div className="xhs-error" role="alert">{error || connectionError || status?.lastError}</div>}
    <div className="xhs-panel-content" ref={scrollRef} onScroll={event => writeXhsCache(`${identityKey}scroll:${tab}:${searchKeyword}`, event.currentTarget.scrollTop)}>
      {tab === 'account' && <section className="xhs-account-view"><div className="xhs-account-mark">小</div><h3>{accountName}</h3><span className="xhs-status-pill">本节点独立连接</span><AccountProfile profile={visibleProfile} loading={profileQuery.loading} onRefresh={refreshProfile} /><SyncState metadata={profileQuery.data} loading={profileQuery.loading} error={profileQuery.error} /><dl className="xhs-connection-details"><div><dt>发布策略</dt><dd>人工审核后发布</dd></div><div><dt>目标账号</dt><dd>{status?.accountId || '尚未取得稳定账号身份，暂不能发布'}</dd></div><div><dt>评论读取</dt><dd>{capabilities?.noteCommentsSupported ? '支持按笔记加载' : '当前连接尚未确认支持'}</dd></div></dl><div className="xhs-account-actions"><button onClick={() => connectionAction('refresh')} disabled={loading}>刷新状态</button><button className="danger" onClick={() => connectionAction('reset')} disabled={loading || !can('integration.manage')}>重新登录</button></div></section>}
      {tab === 'search' && <section><form className="xhs-search" onSubmit={event => { event.preventDefault(); if (!keyword.trim()) return; measureSearch(keyword.trim() === searchKeyword ? 'refresh-search' : 'search', keyword.trim()); setOpenedNote(null); if (keyword.trim() === searchKeyword) searchQuery.refresh(); else setSearchKeyword(keyword.trim()) }}><input value={keyword} onChange={event => setKeyword(event.target.value)} placeholder="搜索笔记" aria-label="搜索笔记关键词" /><button disabled={!keyword.trim()}>搜索</button></form><SyncState metadata={searchQuery.data} loading={searchQuery.loading} error={searchQuery.error} />{searchKeyword && !searchQuery.loading && !searchQuery.error && searchQuery.data?.items.length === 0 && <div className="xhs-empty">“{searchKeyword}”没有匹配的笔记</div>}{!searchKeyword && <div className="xhs-empty">输入关键词搜索笔记</div>}<div className="xhs-search-results" ref={resultsRef}>{searchQuery.data?.items.map((note, index) => <button key={note.noteRef} className="xhs-note-row" onClick={() => openNote(note)}>{note.coverUrl ? <img src={xhsImageUrl(note.coverUrl)} referrerPolicy="no-referrer" alt="" loading={index < 4 ? 'eager' : 'lazy'} fetchPriority={index < 2 ? 'high' : 'auto'} decoding="async" /> : <span className="xhs-note-cover">图文</span>}<div><strong>{note.title || '无标题笔记'}</strong><small>{note.author || '未知作者'} · {note.likedCount || '0'} 赞</small></div></button>)}</div>{capabilities?.searchPaginationSupported === false && <p className="xhs-capability-note">当前连接器未提供搜索分页，显示本次返回结果。</p>}</section>}
      {tab === 'notes' && <><SyncState metadata={profileQuery.data} loading={profileQuery.loading} error={profileQuery.error} /><ProfileNotes profile={profileQuery.data} loading={profileQuery.loading} onOpen={openNote} /><button onClick={profileQuery.refresh} disabled={profileQuery.loading}>刷新账号笔记</button></>}
      {tab === 'notifications' && <MentionInbox key={identityKey} nodeId={node.id} cacheKey={`${identityKey}mentions`} />}
      {tab === 'review' && <div className="xhs-draft-list">
        <label className="xhs-review-filter">稿件状态<select aria-label="稿件状态" value={review.status} onChange={event => review.setStatus(event.target.value)}>
          <option value="ALL">全部记录</option>{(['PENDING_REVIEW', 'CHANGES_REQUESTED', 'NEEDS_RECONCILIATION', 'FAILED', 'APPROVED', 'PUBLISHING', 'SCHEDULED', 'PUBLISHED', 'CANCELLED'] as const).map(value => <option key={value} value={value}>{statusLabel(value)}</option>)}
        </select></label>
        <small>本节点共有 {reviewCount} 条待审核稿件，数量不受当前分页和筛选影响。</small>
        {draftsError && <div className="xhs-error" role="alert">{draftsError}</div>}
        <button disabled={draftsLoading} onClick={loadDrafts}>{draftsLoading ? '刷新中…' : '刷新审核和发布结果'}</button>
        <ReviewPageControls name="发文稿" controls={review.publications} loading={draftsLoading} />
        {!draftsError && !drafts.length && <div className="xhs-empty">{draftsLoading ? '正在加载发文稿…' : '此页没有符合条件的发文稿'}</div>}
        {drafts.map(draft => <DraftCard key={draft.id} draft={draft} status={status!} onChanged={loadDrafts} onError={handleApiError} />)}
        <ReviewPageControls name="评论回复" controls={review.replies} loading={draftsLoading} />
        {!draftsError && !replyDrafts.length && <div className="xhs-empty">{draftsLoading ? '正在加载回复稿…' : '此页没有符合条件的回复稿'}</div>}
        {replyDrafts.map(draft => <ReplyDraftCard key={draft.id} draft={draft} status={status!} onChanged={loadDrafts} onError={handleApiError} />)}
      </div>}
    </div>
    {openedNote && <div className="xhs-note-modal" onMouseDown={event => { if (event.target === event.currentTarget) setOpenedNote(null) }}><article><button aria-label="关闭" onClick={() => setOpenedNote(null)}>×</button><div ref={noteRef}><NoteDetail key={`${identityKey}:${openedNote.noteRef}`} data={noteQuery.data?.data || null} preview={openedNote} nodeId={node.id} commentsSupported={capabilities?.noteCommentsSupported === true} cachePrefix={identityKey} loading={noteQuery.loading} syncError={noteQuery.error} onRetry={noteQuery.refresh} /></div><SyncState metadata={noteQuery.data} loading={noteQuery.loading} /></article></div>}
  </div>
}

function ReviewPageControls({ name, controls, loading }: { name: string; controls: ReturnType<typeof useXhsDrafts>['publications']; loading: boolean }) {
  return <div className="xhs-review-page-controls"><strong>{name} · 第 {controls.page} 页</strong>
    <button aria-label={`${name}第一页`} onClick={controls.first} disabled={controls.page === 1}>第一页</button>
    <button aria-label={`${name}上一页`} onClick={controls.previous} disabled={loading || controls.page === 1}>上一页</button>
    <button aria-label={`${name}下一页`} onClick={controls.next} disabled={loading || !controls.hasNext}>下一页</button>
  </div>
}

function SyncState({ metadata, loading, error }: { metadata?: XiaohongshuSyncMetadata | null; loading: boolean; error?: string }) {
  const label = metadata?.retryPending ? `连接暂时中断，约 ${Math.max(1, Math.ceil((metadata.retryAfterMillis || 0) / 1000))} 秒后自动重试（${metadata.consecutiveFailures || 1}/2）` : metadata?.syncStatus === 'PENDING' ? '排队中' : metadata?.syncStatus === 'SYNCING' ? '同步中' : loading ? '正在读取' : error || metadata?.syncStatus === 'ERROR' ? '同步失败' : metadata?.lastSyncedAt ? '已同步' : ''
  if (!label && !error) return null
  return <div className={`xhs-sync-summary${error ? ' xhs-error' : ''}`} role="status"><span>{label}{metadata?.stale ? ' · 保留上次可用内容' : ''}</span>{metadata?.lastSyncedAt && <small>最近更新 {new Date(metadata.lastSyncedAt).toLocaleString()}</small>}{(metadata?.queueMillis != null || metadata?.remoteMillis != null) && <small>排队 {metadata.queueMillis ?? '—'} ms · 远端 {metadata.remoteMillis ?? '—'} ms</small>}{error && <small>{error}</small>}</div>
}

function MentionInbox({ nodeId, cacheKey }: { nodeId: string; cacheKey: string }) {
  const [data, setData] = useState<Record<string, unknown> | null>(() => readXhsCache(cacheKey))
  const [loading, setLoading] = useState(false); const [error, setError] = useState('')
  const mounted = useRef(true)
  useEffect(() => { mounted.current = true; return () => { mounted.current = false } }, [])
  const load = async () => { setLoading(true); setError(''); try { const next = await xiaohongshuApi.notifications(nodeId); if (mounted.current) { writeXhsCache(cacheKey, next); setData(next) } } catch (exception: any) { if (mounted.current) setError(exception.response?.data?.error || '提及通知加载失败') } finally { if (mounted.current) setLoading(false) } }
  const rows = useMemo(() => collectComments(data), [data])
  return <section><h3>提及通知</h3><p className="xhs-capability-note">这里显示提及你的通知，并非完整评论收件箱。笔记评论请打开对应笔记单独加载。</p><button onClick={load} disabled={loading}>{loading ? '正在读取…' : '读取最新提及'}</button>{error && <div className="xhs-error" role="alert">{error}</div>}{data && rows.length === 0 && <div className="xhs-empty">当前返回结果没有可显示的提及通知</div>}<div className="xhs-comment-list">{rows.map(row => <article key={row.id}><strong>{row.user || '小红书用户'}</strong><p>{row.content}</p></article>)}</div></section>
}

function collectComments(value: unknown, found: Array<{ id: string; content: string; user: string; likedCount: string }> = []) {
  if (!value || found.length >= 100) return found
  if (Array.isArray(value)) value.forEach(item => collectComments(item, found))
  else if (typeof value === 'object') {
    const row = value as Record<string, any>; const id = String(row.comment_id || row.commentId || row.id || '')
    const content = String(row.comment_text || row.content || row.text || row.comment || '')
    const user = String(row.from?.nickname || row.userInfo?.nickname || row.user?.nickname || row.user?.nickName || row.nickname || '')
    const likedCount = String(row.likeCount || row.likedCount || row.like_count || '')
    const isComment = Boolean(row.comment_id || row.commentId || row.from || row.userInfo || row.subComments || row.sub_comments || row.subCommentCount !== undefined)
    if (isComment && id && content && !found.some(item => item.id === id)) found.push({ id, content, user, likedCount })
    Object.values(row).forEach(item => collectComments(item, found))
  }
  return found
}

function targetMatches(draft: { targetAccountId?: string; targetAccountGeneration?: number; targetConnectionId?: string }, status: XiaohongshuConnectionStatus) {
  return !!status.accountId && draft.targetAccountId === status.accountId && draft.targetAccountGeneration === status.accountGeneration && draft.targetConnectionId === status.connectionId
}

function safeNoteUrl(value?: string): string | undefined {
  if (!value) return undefined
  try { const url = new URL(value); return url.protocol === 'https:' && /(^|\.)(xiaohongshu\.com|xhslink\.com)$/.test(url.hostname) ? url.href : undefined } catch { return undefined }
}

function DraftCard({ draft, status, onChanged, onError }: { draft: PublicationDraft; status: XiaohongshuConnectionStatus; onChanged: () => void; onError: (error: any, fallback: string) => void }) {
  const { can } = useOrganizationCapabilities()
  const reauthenticate = useReauthentication()
  const secured = async (action: () => Promise<unknown>) => { await reauthenticate(); return action() }
  const [reason, setReason] = useState(''); const [busy, setBusy] = useState(false)
  const [editing, setEditing] = useState(false)
  const [checkResult, setCheckResult] = useState<'published' | 'unpublished' | ''>('')
  const [noteUrl, setNoteUrl] = useState('')
  const targetValid = targetMatches(draft, status)
  const run = async (action: () => Promise<unknown>) => { setBusy(true); try { await action(); onChanged() } catch (exception) { onError(exception, '稿件操作失败') } finally { setBusy(false) } }
  const url = safeNoteUrl(draft.externalNoteUrl)
  const editable = can('task.run') && ['PENDING_REVIEW', 'CHANGES_REQUESTED', 'FAILED', 'CANCELLED'].includes(draft.status)
  return <article className="xhs-draft-card">
    <header><span data-status={draft.status}>{statusLabel(draft.status)}</span><time>版本 {draft.revision || 1} · {new Date(draft.updatedAt).toLocaleString()}</time></header>
    <div className="xhs-draft-images">{draft.assets.map(asset => <ArtifactImage key={asset.id} nodeId={draft.requesterNodeId} artifactId={asset.artifactId} name={asset.fileName} previewUrl={asset.previewUrl} />)}</div>
    <h3>{draft.title}</h3><p>{draft.content}</p>{draft.tags.length > 0 && <div className="xhs-tags">{draft.tags.map(tag => <span key={tag}>#{tag}</span>)}</div>}
    <div className="xhs-draft-target">目标账号：{draft.targetAccountId || '待重新确认'}{draft.scheduleAt && <><br />计划时间：{draft.scheduleAt.replace('T', ' ')}（{draft.scheduleTimezone || 'Asia/Shanghai'}）</>}</div>
    {!targetValid && editable && <div className="xhs-error">连接或账号已经变更。请编辑并重新确认当前账号后提交审核。</div>}
    {draft.lastError && <div className="xhs-error">{draft.lastError}</div>}{draft.rejectionReason && <div className="xhs-rejection">驳回原因：{draft.rejectionReason}</div>}
    {url && <a className="xhs-published-link" href={url} target="_blank" rel="noopener noreferrer">打开已发布笔记 ↗</a>}
    {draft.status === 'PUBLISHED' && !url && <p>已发布，连接器未返回可用链接，请在目标账号的主页核对。</p>}
    {draft.status === 'FAILED' && <p>已确认发布失败，可修改稿件后重新审核。</p>}
    {can('publication.approve') && draft.status === 'NEEDS_RECONCILIATION' && <form className="xhs-edit-form" onSubmit={event => { event.preventDefault(); void run(() => secured(() => xiaohongshuApi.reconcileDraft(draft.id, checkResult === 'published', noteUrl.trim(), reason.trim()))) }}><h4>核对发布结果</h4><p>请先在目标账号主页检查，确认结果前不要重复发布。</p><label>实际结果<select aria-label="实际结果" value={checkResult} onChange={event => setCheckResult(event.target.value as typeof checkResult)} required><option value="">请选择核对结果</option><option value="published">已找到发布笔记</option><option value="unpublished">确认未发布</option></select></label>{checkResult === 'published' && <label>笔记链接<input type="url" value={noteUrl} onChange={event => setNoteUrl(event.target.value)} placeholder="https://www.xiaohongshu.com/…" required /></label>}<label>核对依据<textarea value={reason} onChange={event => setReason(event.target.value)} placeholder="填写检查的账号、时间和结果" required /></label><button disabled={busy || !checkResult || !reason.trim() || (checkResult === 'published' && !safeNoteUrl(noteUrl))}>保存核对结果</button></form>}
    {!editing && editable && <button onClick={() => setEditing(true)} disabled={busy}>修改并重新提交审核</button>}
    {editing && <DraftEditor key={draft.id} draft={draft} account={status} onClose={() => setEditing(false)} onChanged={() => { setEditing(false); onChanged() }} onError={onError} />}
    {can('publication.approve') && draft.status === 'PENDING_REVIEW' && !editing && <footer><textarea value={reason} onChange={event => setReason(event.target.value)} placeholder="驳回时填写修改意见" /><div><button onClick={() => void run(() => xiaohongshuApi.rejectDraft(draft.id, reason.trim()))} disabled={busy || !reason.trim()}>驳回</button><button className="primary" disabled={busy || !targetValid} onClick={() => { if (confirm(`确认使用账号“${status.accountName || status.accountId}”${draft.scheduleAt ? '按计划发布' : '发布'}“${draft.title}”？`)) void run(() => secured(() => xiaohongshuApi.approveAndPublish(draft.id))) }}>{busy ? '处理中…' : draft.scheduleAt ? '批准定时发布' : '批准并发布'}</button></div></footer>}
    {can('task.run') && ['PENDING_REVIEW', 'CHANGES_REQUESTED', 'APPROVED', 'SCHEDULED', 'FAILED'].includes(draft.status) && <details className="xhs-cancel"><summary>取消稿件或定时任务</summary><textarea value={reason} onChange={event => setReason(event.target.value)} placeholder="填写取消原因" /><button disabled={busy || !reason.trim()} onClick={() => { if (confirm('确定取消此稿件的发布？')) void run(() => xiaohongshuApi.cancelDraft(draft.id, reason.trim())) }}>确认取消</button></details>}
    <DraftHistory entries={draft.history || []} />
  </article>
}

function DraftEditor({ draft, account, onClose, onChanged, onError }: { draft: PublicationDraft; account: XiaohongshuConnectionStatus; onClose: () => void; onChanged: () => void; onError: (error: any, fallback: string) => void }) {
  const [version] = useState(draft.version)
  const [title, setTitle] = useState(draft.title); const [content, setContent] = useState(draft.content)
  const [tags, setTags] = useState(draft.tags.join('，')); const [visibility, setVisibility] = useState(draft.visibility)
  const [original, setOriginal] = useState(draft.originalContent)
  const [scheduleAt, setScheduleAt] = useState(draft.scheduleAt?.slice(0, 16) || '')
  const [timezone, setTimezone] = useState(draft.scheduleTimezone || 'Asia/Shanghai')
  const [assets, setAssets] = useState(draft.assets)
  const [files, setFiles] = useState<File[]>([])
  const confirmKey = `${account.connectionId}:${account.accountId}:${account.accountGeneration}`
  const [confirmedFor, setConfirmedFor] = useState('')
  const confirmed = confirmedFor === confirmKey
  const [busy, setBusy] = useState(false)
  return <form className="xhs-edit-form" onSubmit={async event => {
    event.preventDefault(); setBusy(true)
    try {
      const imageRefs = assets.map(asset => asset.artifactId)
      for (const file of files) imageRefs.push((await artifactApi.upload(draft.requesterNodeId, file)).id)
      await xiaohongshuApi.reviseDraft(draft.id, { version, confirmAccount: confirmed, title: title.trim(), content: content.trim(), tags: tags.split(/[,，\n]/).map(tag => tag.trim().replace(/^#/, '')).filter(Boolean), visibility, originalContent: original, scheduleAt: scheduleAt || null, scheduleTimezone: timezone, imageRefs })
      onChanged()
    } catch (exception) { onError(exception, '修改稿件失败，请检查内容或刷新版本') }
    finally { setBusy(false) }
  }}><h4>编辑草稿并重提</h4><label>标题<input value={title} onChange={event => setTitle(event.target.value)} required /></label><small>{[...title].length}/20 字</small><label>正文<textarea rows={7} value={content} onChange={event => setContent(event.target.value)} required /></label><label>话题（逗号分隔）<input value={tags} onChange={event => setTags(event.target.value)} /></label><label>可见范围<select value={visibility} onChange={event => setVisibility(event.target.value as typeof visibility)}><option value="PUBLIC">公开</option><option value="PRIVATE">仅自己可见</option><option value="MUTUAL_FRIENDS">互相关注可见</option></select></label><label className="xhs-check"><input type="checkbox" checked={original} onChange={event => setOriginal(event.target.checked)} />声明原创</label><label>定时发布时间（留空则批准后发布）<input type="datetime-local" value={scheduleAt} onChange={event => setScheduleAt(event.target.value)} /></label><label>计划时区<input list="xhs-timezones" value={timezone} onChange={event => setTimezone(event.target.value)} required /><datalist id="xhs-timezones"><option value="Asia/Shanghai" /><option value="UTC" /><option value="Asia/Tokyo" /><option value="America/New_York" /><option value="Europe/London" /></datalist></label><label>发布图片（{assets.length + files.length}/18）</label><ul className="xhs-edit-assets">{assets.map(asset => <li key={asset.id}><span>{asset.fileName}</span><button type="button" onClick={() => setAssets(previous => previous.filter(item => item.id !== asset.id))}>移除</button></li>)}{files.map((file, index) => <li key={`${file.name}:${index}`}><span>{file.name}</span><button type="button" onClick={() => setFiles(previous => previous.filter((_, itemIndex) => itemIndex !== index))}>移除</button></li>)}</ul><input type="file" accept="image/*" multiple onChange={event => { setFiles(previous => [...previous, ...Array.from(event.target.files || [])]); event.target.value = '' }} /><label className="xhs-check"><input type="checkbox" checked={confirmed} onChange={event => setConfirmedFor(event.target.checked ? confirmKey : '')} required disabled={!account.accountId} />确认新版本使用账号“{account.accountName || account.accountId || '身份未确认'}”（{account.accountId || '请先刷新登录状态'}）重新审核</label><div className="xhs-edit-actions"><button type="button" onClick={onClose} disabled={busy}>放弃修改</button><button className="primary" disabled={busy || !confirmed || !account.accountId || [...title].length > 20 || assets.length + files.length === 0 || assets.length + files.length > 18}>{busy ? '提交中…' : '提交新版本审核'}</button></div></form>
}

function ReplyDraftCard({ draft, status, onChanged, onError }: { draft: XiaohongshuReplyDraft; status: XiaohongshuConnectionStatus; onChanged: () => void; onError: (error: any, fallback: string) => void }) {
  const { can } = useOrganizationCapabilities()
  const reauthenticate = useReauthentication()
  const secured = async (action: () => Promise<unknown>) => { await reauthenticate(); return action() }
  const [reason, setReason] = useState(''); const [busy, setBusy] = useState(false)
  const [editing, setEditing] = useState(false); const [content, setContent] = useState(draft.content)
  const confirmKey = `${status.connectionId}:${status.accountId}:${status.accountGeneration}`
  const [confirmedFor, setConfirmedFor] = useState('')
  const confirmed = confirmedFor === confirmKey
  const [editVersion, setEditVersion] = useState(draft.version)
  const [sent, setSent] = useState('')
  const targetValid = targetMatches(draft, status)
  const run = async (action: () => Promise<unknown>) => { setBusy(true); try { await action(); setEditing(false); onChanged() } catch (exception) { onError(exception, '回复操作失败') } finally { setBusy(false) } }
  let history: DraftHistoryEntry[] = []
  try { const parsed = JSON.parse(draft.historyJson || '[]'); if (Array.isArray(parsed)) history = parsed } catch { /* No valid recorded history. */ }
  return <article className="xhs-draft-card xhs-reply-card"><header><span data-status={draft.status}>{statusLabel(draft.status)}</span><time>评论回复 · 版本 {draft.revision || 1}</time></header>{draft.commentPreview && <blockquote>{draft.commentPreview}</blockquote>}<small>原评论 {draft.commentId} · 目标账号 {draft.targetAccountId || '待确认'}</small><p>{draft.content}</p>{draft.lastError && <div className="xhs-error">{draft.lastError}</div>}{draft.rejectionReason && <div className="xhs-rejection">驳回原因：{draft.rejectionReason}</div>}
    {!targetValid && ['PENDING_REVIEW', 'CHANGES_REQUESTED', 'FAILED'].includes(draft.status) && <div className="xhs-error">目标账号已变更，请修改并重新确认账号。</div>}
    {can('task.run') && ['PENDING_REVIEW', 'CHANGES_REQUESTED', 'FAILED'].includes(draft.status) && <button onClick={() => { setContent(draft.content); setEditVersion(draft.version); setConfirmedFor(''); setEditing(!editing) }}>修改回复并重提</button>}
    {editing && <form className="xhs-edit-form" onSubmit={event => { event.preventDefault(); void run(() => xiaohongshuApi.reviseReply(draft.id, editVersion, content.trim(), confirmed)) }}><label>回复内容<textarea value={content} onChange={event => setContent(event.target.value)} maxLength={2000} required /></label><label className="xhs-check"><input type="checkbox" checked={confirmed} onChange={event => setConfirmedFor(event.target.checked ? confirmKey : '')} required />确认当前目标账号 {status.accountName || status.accountId}</label><button disabled={busy || !confirmed || !status.accountId || !content.trim()}>重新提交审核</button></form>}
    {can('publication.approve') && draft.status === 'PENDING_REVIEW' && !editing && <footer><textarea value={reason} onChange={event => setReason(event.target.value)} placeholder="驳回时填写修改意见" /><div><button onClick={() => void run(() => xiaohongshuApi.rejectReply(draft.id, reason.trim()))} disabled={busy || !reason.trim()}>驳回</button><button className="primary" disabled={busy || !targetValid} onClick={() => { if (confirm(`确认使用账号“${status.accountName || status.accountId}”发送此回复？`)) void run(() => secured(() => xiaohongshuApi.approveReply(draft.id))) }}>批准回复</button></div></footer>}
    {can('publication.approve') && draft.status === 'NEEDS_RECONCILIATION' && <form className="xhs-edit-form" onSubmit={event => { event.preventDefault(); void run(() => secured(() => xiaohongshuApi.reconcileReply(draft.id, sent === 'yes', reason.trim()))) }}><h4>核对回复结果</h4><p>先在目标账号检查原评论下的回复，避免重复发送。</p><label>是否已发送<select aria-label="是否已发送" value={sent} onChange={event => setSent(event.target.value)} required><option value="">选择核对结果</option><option value="yes">确认已发送</option><option value="no">确认未发送</option></select></label><label>核对依据<textarea value={reason} onChange={event => setReason(event.target.value)} required /></label><button disabled={busy || !sent || !reason.trim()}>保存核对结果</button></form>}
    <DraftHistory entries={history} />
  </article>
}

function DraftHistory({ entries }: { entries: DraftHistoryEntry[] }) {
  if (!entries.length) return null
  const actionNames: Record<string, string> = { SUBMITTED: '首次提交', REJECTED: '驳回', APPROVED: '批准', REVISION_SNAPSHOT: '历史版本', RESUBMITTED: '重新提交', RECONCILED: '人工核对', PUBLISHED: '已发布', FAILED: '失败', CANCELLED: '取消', SCHEDULED: '定时发布', NEEDS_RECONCILIATION: '需核对' }
  return <details className="xhs-history"><summary>版本与审核记录（{entries.length}）</summary>{entries.slice().reverse().map((entry, index) => <article key={`${entry.at}:${index}`}><strong>版本 {entry.revision} · {actionNames[entry.action] || entry.action}</strong><small>{new Date(entry.at).toLocaleString()} · 操作者 {entry.actorAccountId || '系统'}</small>{entry.reason && <p>{entry.reason}</p>}{entry.action === 'REVISION_SNAPSHOT' && <details><summary>查看此版本内容</summary><h4>{entry.title}</h4><p>{entry.content}</p><small>目标账号 {entry.targetAccountId}</small></details>}</article>)}</details>
}

function ArtifactImage({ nodeId, artifactId, name, previewUrl }: { nodeId: string; artifactId: string; name: string; previewUrl?: string }) {
  const [url, setUrl] = useState('')
  const [error, setError] = useState('')
  useEffect(() => {
    let active = true; let local = ''
    setUrl(''); setError('')
    const read = previewUrl ? artifactApi.downloadPreview(previewUrl) : artifactApi.downloadBinary(nodeId, artifactId)
    read.then(blob => { if (!active) return; if (!blob.type.startsWith('image/')) throw new Error('图片响应格式不正确'); local = URL.createObjectURL(blob); setUrl(local) }).catch((exception: any) => { if (active) setError(exception.response?.status === 404 ? '缺少审核快照，请重提稿件' : '图片加载失败') })
    return () => { active = false; if (local) URL.revokeObjectURL(local) }
  }, [nodeId, artifactId, previewUrl])
  return url ? <img src={url} alt={name} onError={() => { setUrl(''); setError('图片无法显示') }} /> : <span title={name}>{error || `正在加载 ${name}`}</span>
}

function AccountProfile({ profile, loading, onRefresh }: { profile: XiaohongshuProfile | null; loading: boolean; onRefresh: () => void }) {
  const basic = profile?.userBasicInfo
  const interactions = profile?.interactions || []
  const noteCount = profile?.notes?.length || 0
  return <section className="xhs-account-profile">
    <header><strong>账号信息</strong><button onClick={onRefresh} disabled={loading}>{loading ? '加载中' : basic ? '刷新资料' : '加载资料'}</button></header>
    {loading && !basic ? <div className="xhs-profile-loading">后台正在同步账号信息...</div> : basic ? <>
      <div className="xhs-profile-identity"><div><strong>{basic.nickname || '未提供昵称'}</strong>{basic.redId && <small>小红书号 {basic.redId}</small>}</div>{basic.ipLocation && <span>{basic.ipLocation}</span>}</div>
      {basic.desc && <p>{basic.desc}</p>}
      <div className="xhs-profile-stats">
        {interactions.map((item, index) => <div key={`${item.type || item.name}-${index}`}><strong>{item.count || '0'}</strong><small>{item.name || interactionLabel(item.type)}</small></div>)}
        <div><strong>{noteCount}</strong><small>笔记</small></div>
      </div>
    </> : <div className="xhs-profile-loading">点击加载资料，查看账号介绍与统计</div>}
  </section>
}

function interactionLabel(type?: string) {
  return ({ follows: '关注', fans: '粉丝', interaction: '获赞与收藏' } as Record<string, string>)[type || ''] || '互动'
}

function ProfileNotes({ profile, loading, onOpen }: { profile: XiaohongshuProfile | null; loading: boolean; onOpen: (note: XiaohongshuAccountNote) => void }) {
  const notes = profile?.notes || []
  if (loading && notes.length === 0) return <div className="xhs-empty">后台正在逐步同步账号笔记...</div>
  if (notes.length === 0) return <div className="xhs-empty">当前账号没有可显示的笔记</div>
  return <div className="xhs-profile-notes">{notes.map((note, index) => <button type="button" key={note.noteRef} onClick={() => onOpen(note)}>{note.coverUrl ? <img src={xhsImageUrl(note.coverUrl)} referrerPolicy="no-referrer" alt="" loading={index < 4 ? 'eager' : 'lazy'} decoding="async" /> : <span className="xhs-note-cover">图文</span>}<strong>{note.title || '无标题笔记'}</strong><small>{note.likedCount || '0'} 赞 · {note.commentCount || '0'} 评论</small></button>)}</div>
}

function NoteDetail({ data, preview, loading, syncError, onRetry, nodeId, commentsSupported, cachePrefix }: {
  data: Record<string, unknown> | null
  preview: OpenableNote
  loading: boolean
  syncError?: string
  onRetry: () => void
  nodeId: string
  commentsSupported: boolean
  cachePrefix: string
}) {
  const note = data ? (((data.data as any)?.note || (data as any).note || data) as any) : {}
  const images = Array.isArray(note.imageList) && note.imageList.length > 0 ? note.imageList : preview.coverUrl ? [{ url: preview.coverUrl }] : []
  const author = note.user?.nickname || note.user?.nickName || preview.author || ''
  const cacheKey = `${cachePrefix}comments:${preview.noteRef}`
  const [commentsRequested, setCommentsRequested] = useState(() => !!readXhsCache(cacheKey))
  const fetchComments = useCallback((refresh: boolean, signal?: AbortSignal) => xiaohongshuApi.comments(nodeId, preview.noteRef, refresh, signal), [nodeId, preview.noteRef])
  const commentsQuery = useXhsQuery(commentsSupported && commentsRequested ? cacheKey : null, nodeId, fetchComments, { cacheType: 'NOTE_COMMENTS' })
  const payload = commentsQuery.data?.data as Record<string, any> | null
  const detail = payload?.data || payload
  const comments = detail ? collectComments(detail.comments || detail.note?.comments || null) : null
  const partialComments = detail?.commentsPartial === true || detail?.comments?.hasMore === true
  const loadComments = () => { if (commentsRequested) commentsQuery.refresh(); else setCommentsRequested(true) }
  return <div className="xhs-note-detail"><XhsImageGallery images={images} /><h2>{note.title || preview.title || '无标题笔记'}</h2>{author && <small>{author}</small>}{note.desc && <p>{note.desc}</p>}{loading && <div className="xhs-note-sync-state"><i /><span>正在同步正文，已有内容保持显示</span></div>}{syncError && <div className="xhs-note-sync-error"><span>{syncError}</span><button onClick={onRetry}>重新同步正文</button></div>}
    <section className="xhs-note-comments"><header><strong>笔记评论</strong>{commentsSupported && <button onClick={loadComments} disabled={commentsQuery.loading}>{commentsQuery.loading ? '正在加载…' : comments ? '刷新评论' : '加载评论'}</button>}</header>{!commentsSupported ? <div className="xhs-empty">当前连接尚未确认支持笔记评论读取。</div> : <><SyncState metadata={commentsQuery.data} loading={commentsQuery.loading} error={commentsQuery.error} />{partialComments && <p className="xhs-capability-note">当前为已加载的部分评论。单次读取有时间和数量限制，刷新可能返回相同内容。</p>}{!comments && <div className="xhs-empty">评论按需加载，不影响正文浏览。</div>}{comments?.length === 0 && <div className="xhs-empty">连接器未返回可显示的评论。</div>}<div className="xhs-comment-list">{comments?.map(comment => <article key={comment.id}><strong>{comment.user || '小红书用户'}</strong><p>{comment.content}</p>{comment.likedCount && <small>{comment.likedCount} 赞</small>}</article>)}</div></>}</section>
  </div>
}

function statusLabel(status: PublicationDraft['status']) {
  return ({ PENDING_REVIEW: '待审核', CHANGES_REQUESTED: '需修改', APPROVED: '已批准', PUBLISHING: '发布中', SCHEDULED: '已定时', PUBLISHED: '已发布', FAILED: '发布失败', NEEDS_RECONCILIATION: '需人工核对', CANCELLED: '已取消' } as Record<string, string>)[status] || status
}
