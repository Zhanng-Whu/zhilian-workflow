import { useEffect, useRef, useState } from 'react'
import { messageApi } from '../../shared/api/client'
import { getRequestScope } from '../../shared/api/scope'
import { createLiveSnapshot } from '../../shared/lib/liveSnapshot'
import { emptyMessageWindow, mergeLatestMessages, mergeOlderMessages, replaceMessagePage, type MessageWindow } from './messagePages'

export function useMessageHistory(query = '', nodeId = '', enabled = true) {
  const [viewRevision, setViewRevision] = useState(0)
  const q = query.trim(), key = JSON.stringify([getRequestScope().generation, q, nodeId])
  const [state, setState] = useState<{ key: string; data: MessageWindow; loading: boolean; loadingOlder: boolean; error: string }>({ key, data: emptyMessageWindow(), loading: true, loadingOlder: false, error: '' })
  const session = useRef<{ key: string; active: boolean; more: boolean; controller: AbortController }>()
  useEffect(() => {
    if (!enabled) return
    const current = { key, active: true, more: false, controller: new AbortController() }; session.current = current
    const scope = getRequestScope()
    setState(previous => ({ key, data: previous.key === key ? previous.data : emptyMessageWindow(), loading: true, loadingOlder: false, error: '' }))
    const stop = createLiveSnapshot({
      read: signal => messageApi.page({ q, nodeId }, signal),
      apply: page => setState(previous => previous.key !== key ? previous : { ...previous, data: mergeLatestMessages(previous.data, page), loading: false, error: '' }),
      error: (error: any) => setState(previous => previous.key !== key ? previous : { ...previous, loading: false, error: error.response?.data?.error || '消息同步暂时中断，连接恢复后自动更新' }),
      nodeId, signal: scope.signal, events: window, visibility: document, visible: () => !document.hidden,
    })
    return () => { current.active = false; current.controller.abort(); stop() }
  }, [key, enabled])
  const visible = state.key === key ? state : { key, data: emptyMessageWindow(), loading: true, loadingOlder: false, error: '' }
  const loadOlder = async () => {
    const current = session.current, cursor = visible.data.nextCursor, scope = getRequestScope()
    if (!current?.active || current.key !== key || current.more || !cursor || scope.signal.aborted) return
    current.more = true; setState(previous => ({ ...previous, loadingOlder: true }))
    try {
      const page = await messageApi.page({ q, nodeId, before: cursor }, current.controller.signal)
      if (current.active && !scope.signal.aborted) setState(previous => previous.key !== key ? previous : { ...previous, data: mergeOlderMessages(previous.data, page, cursor), error: '' })
    } catch (error: any) {
      if (current.active && !scope.signal.aborted) setState(previous => previous.key !== key ? previous : { ...previous, error: error.response?.data?.error || '更早消息加载失败，请重试' })
    } finally {
      current.more = false
      if (current.active && !scope.signal.aborted) setState(previous => previous.key !== key ? previous : { ...previous, loadingOlder: false })
    }
  }
  const showLatest = () => {
    setState(previous => previous.key === key && previous.data.pendingLatest ? { ...previous, data: replaceMessagePage(previous.data.pendingLatest), error: '' } : previous)
    setViewRevision(value => value + 1)
  }
  return { messages: visible.data.items, hasMore: visible.data.hasMore, hasNewPage: !!visible.data.pendingLatest, loading: visible.loading, loadingOlder: visible.loadingOlder, error: visible.error, loadOlder, showLatest, viewRevision }
}
