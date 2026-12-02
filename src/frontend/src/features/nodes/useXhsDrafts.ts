import { useCallback, useEffect, useRef, useState } from 'react'
import { xiaohongshuApi } from '../../shared/api/client'
import { getRequestScope } from '../../shared/api/scope'
import type { PublicationDraft, XiaohongshuReplyDraft, XiaohongshuDraftPage } from '../../shared/types'
import { createXhsReviewMonitor, reviewAccessDenied } from './xiaohongshuReview'

type Kind = 'publications' | 'replies'
type Navigation = { identity: string; status: string; publications: Array<string | undefined>; replies: Array<string | undefined> }
const first = (identity: string, status = 'ALL'): Navigation => ({ identity, status, publications: [undefined], replies: [undefined] })
const emptyPage = <T,>(): XiaohongshuDraftPage<T> => ({ items: [], nextCursor: null, hasMore: false, pendingCount: 0 })

export function useXhsDrafts(nodeId: string, identityKey: string, authenticated: boolean, reviewing: boolean) {
  type Publications = XiaohongshuDraftPage<PublicationDraft>
  type Replies = XiaohongshuDraftPage<XiaohongshuReplyDraft>
  type Rows = { publications: Publications; replies: Replies }
  const [navigation, setNavigation] = useState(() => first(identityKey))
  const nav = navigation.identity === identityKey ? navigation : first(identityKey)
  const beforePublication = nav.publications[nav.publications.length - 1], beforeReply = nav.replies[nav.replies.length - 1]
  const key = JSON.stringify([identityKey, nav.status, beforePublication, beforeReply])
  const [state, setState] = useState<{ identity: string; key: string; rows: Rows; pendingCount: number; loading: boolean; error: string }>()
  const active = useRef(reviewing); active.current = reviewing
  const reader = useRef<ReturnType<typeof createXhsReviewMonitor<Publications, Replies>>>()
  const refresh = useCallback(() => { void reader.current?.refresh().catch(() => { /* Displayed by the scoped error callback. */ }) }, [])
  useEffect(() => {
    if (!authenticated) return
    const empty: Rows = { publications: emptyPage(), replies: emptyPage() }
    setState(previous => ({ identity: identityKey, key, rows: empty,
      pendingCount: previous?.identity === identityKey ? previous.pendingCount : 0, loading: true, error: '' }))
    const monitor = createXhsReviewMonitor({
      publications: signal => xiaohongshuApi.draftPage(nodeId, beforePublication, nav.status, signal),
      replies: signal => xiaohongshuApi.replyPage(nodeId, beforeReply, nav.status, signal),
      apply: rows => setState({ identity: identityKey, key, rows,
        pendingCount: rows.publications.pendingCount + rows.replies.pendingCount, loading: false, error: '' }),
      loading: () => setState(previous => previous?.key === key ? { ...previous, loading: true } : previous),
      error: (error: any) => setState(previous => ({ identity: identityKey, key,
        rows: reviewAccessDenied(error) ? empty : previous?.key === key ? previous.rows : empty,
        pendingCount: reviewAccessDenied(error) ? 0 : previous?.identity === identityKey ? previous.pendingCount : 0,
        loading: false, error: error.response?.data?.error || '审核列表暂时无法更新，已保留上次内容，请重试',
      })),
      signal: getRequestScope().signal, events: window, visibility: document,
      visible: () => active.current && !document.hidden,
    })
    reader.current = monitor
    if (!document.hidden) void monitor.refresh().catch(() => {})
    return () => { if (reader.current === monitor) reader.current = undefined; monitor.stop() }
  }, [nodeId, identityKey, authenticated, key, beforePublication, beforeReply, nav.status])
  useEffect(() => { if (reviewing && !document.hidden) refresh() }, [reviewing, refresh])
  const current = authenticated && state?.key === key ? state : undefined
  const loading = current?.loading ?? authenticated
  const controls = (kind: Kind) => ({
    page: nav[kind].length, hasNext: !!current?.rows[kind].hasMore,
    next: () => { const cursor = current?.rows[kind].nextCursor
      if (cursor && !loading) setNavigation({ ...nav, [kind]: [...nav[kind], cursor] }) },
    previous: () => { if (!loading && nav[kind].length > 1) setNavigation({ ...nav, [kind]: nav[kind].slice(0, -1) }) },
    first: () => setNavigation({ ...nav, [kind]: [undefined] }),
  })
  return { drafts: current?.rows.publications.items || [], replyDrafts: current?.rows.replies.items || [],
    pendingCount: authenticated && state?.identity === identityKey ? state.pendingCount : 0,
    loading, error: current?.error || '', refresh, status: nav.status,
    setStatus: (status: string) => setNavigation(first(identityKey, status)),
    publications: controls('publications'), replies: controls('replies') }
}
