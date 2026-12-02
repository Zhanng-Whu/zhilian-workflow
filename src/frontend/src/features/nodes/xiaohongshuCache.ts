import { useCallback, useEffect, useRef, useState } from 'react'
import { getRequestScope } from '../../shared/api/scope'
import type { XiaohongshuSyncMetadata } from '../../shared/types'
import { bindXhsReadWakeups, createXhsReadLoop, retryableXhsReadError } from './xiaohongshuReadLoop'
import { createSharedReads } from '../../shared/lib/sharedReads'

const records = new Map<string, { value: unknown; at: number }>()
const requests = createSharedReads()
const MAX_RECORDS = 150
const MAX_AGE = 10 * 60 * 1000

export function readXhsCache<T>(key: string): T | null {
  const cached = records.get(key)
  if (!cached || Date.now() - cached.at > MAX_AGE) { records.delete(key); return null }
  return cached.value as T
}
export function writeXhsCache<T>(key: string, value: T) {
  records.delete(key); records.set(key, { value, at: Date.now() })
  if (records.size > MAX_RECORDS) records.delete(records.keys().next().value as string)
}
export function clearXhsCache(prefix = '') {
  for (const key of records.keys()) if (key.startsWith(prefix)) records.delete(key)
  requests.clear(prefix)
}
window.addEventListener('coworker-workspace-changed', () => clearXhsCache())

export function xhsNodeCacheKey(nodeId: string) {
  const scope = getRequestScope()
  return `${scope.accountId}:${scope.workspaceId}:${nodeId}:`
}

export function isSyncing(status?: string) { return status === 'PENDING' || status === 'SYNCING' }

/** Cached data stays visible while the same job progresses. Realtime wakes a cache read;
 * fallback polling lasts until a terminal status, unmount, or workspace change. */
export function useXhsQuery<T extends XiaohongshuSyncMetadata>(key: string | null, nodeId: string, fetcher: (refresh: boolean, signal?: AbortSignal) => Promise<T>, options: { active?: boolean; cacheType?: string } = {}) {
  const enabled = options.active !== false, cacheType = options.cacheType
  const [state, setState] = useState<{ key: string | null; data: T | null; loading: boolean; error: string }>({ key, data: key ? readXhsCache<T>(key) : null, loading: !!key, error: '' })
  const [revision, setRevision] = useState(0)
  const forceRef = useRef(false)
  const refresh = useCallback(() => { forceRef.current = true; setRevision(value => value + 1) }, [])
  useEffect(() => {
    if (!key) { setState({ key, data: null, loading: false, error: '' }); return }
    if (!enabled) return
    const snapshot = getRequestScope()
    const consumer = new AbortController()
    let active = true
    let latest = readXhsCache<T>(key)
    const force = forceRef.current; forceRef.current = false
    setState({ key, data: readXhsCache<T>(key), loading: true, error: '' })
    const loop = createXhsReadLoop(async (refreshRemote) => {
      if (!active || snapshot.signal.aborted) return false
      try {
        // A manual refresh must not be swallowed by an ordinary cache read already in flight.
        const result = await requests.read(`${key}:${refreshRemote ? 'refresh' : 'read'}`, consumer.signal, signal => fetcher(refreshRemote, signal))
        if (!active || snapshot.signal.aborted) return false
        latest = result
        writeXhsCache(key, result)
        setState({ key, data: result, loading: isSyncing(result.syncStatus) || result.retryPending === true, error: result.syncStatus === 'ERROR' ? result.lastSyncError || '同步失败，请重试' : '' })
        return isSyncing(result.syncStatus) || result.retryPending === true
      } catch (exception: any) {
        if (!active || snapshot.signal.aborted) return false
        const retryable = retryableXhsReadError(exception)
        setState(previous => ({ ...previous, loading: false, error: exception.response?.data?.error || (retryable ? '连接暂时中断，保留已有内容，恢复后自动更新' : '读取失败，请重试') }))
        return retryable ? 'retry' : false
      }
    }, () => !document.hidden)
    const unbind = bindXhsReadWakeups(window, document, nodeId, () => loop.request(), () => !document.hidden,
      () => ({ cacheType, jobId: latest?.jobId, connectionId: latest?.connectionId, accountGeneration: latest?.accountGeneration }))
    const stop = () => { active = false; loop.stop(); unbind(); consumer.abort() }
    snapshot.signal.addEventListener('abort', stop, { once: true })
    loop.request(force)
    return () => { snapshot.signal.removeEventListener('abort', stop); stop() }
  }, [key, fetcher, nodeId, revision, enabled, cacheType])
  const visible = state.key === key ? state : { key, data: key ? readXhsCache<T>(key) : null, loading: !!key, error: '' }
  return { ...visible, loading: enabled && visible.loading, refresh }
}
