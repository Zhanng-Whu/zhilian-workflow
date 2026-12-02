import { useEffect, useState } from 'react'
import { messageApi } from '../../shared/api/client'
import { getRequestScope } from '../../shared/api/scope'
import { createLiveSnapshot } from '../../shared/lib/liveSnapshot'
import type { MessagePage } from './messagePages'

/** Refresh the current pending page, not an accumulated history: decisions on
 * another device must disappear, even when older than the latest 50 messages. */
export function useApprovalInbox(nodeId: string, enabled: boolean) {
  const [cursors, setCursors] = useState<Array<string | undefined>>([undefined])
  const cursor = cursors[cursors.length - 1]
  const key = JSON.stringify([getRequestScope().generation, nodeId, cursor])
  const [state, setState] = useState<{ key: string; page: MessagePage; loading: boolean; error: string }>()
  useEffect(() => {
    if (!enabled) return
    setState({ key, page: { items: [], nextCursor: null, hasMore: false }, loading: true, error: '' })
    return createLiveSnapshot({
      read: () => messageApi.approvals({ nodeId, before: cursor }),
      apply: page => setState({ key, page, loading: false, error: '' }),
      error: (error: any) => setState(previous => previous?.key === key ? { ...previous, loading: false, error: error.response?.data?.error || '待审批同步中断，已保留上次结果，请恢复连接后重试' } : previous),
      signal: getRequestScope().signal, events: window, visibility: document, visible: () => !document.hidden,
    })
  }, [key, enabled])
  const current = state?.key === key ? state : undefined
  return {
    messages: current?.page.items || [], loading: current?.loading ?? true, error: current?.error || '',
    page: cursors.length, hasNext: !!current?.page.hasMore,
    next: () => { if (current?.page.nextCursor && !current.loading) setCursors(previous => [...previous, current.page.nextCursor!]) },
    previous: () => setCursors(previous => previous.length > 1 ? previous.slice(0, -1) : previous),
    first: () => setCursors([undefined]),
  }
}
