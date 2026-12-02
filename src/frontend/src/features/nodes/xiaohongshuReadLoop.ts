export { createReadLoop as createXhsReadLoop } from '../../shared/lib/readLoop'

export function retryableXhsReadError(error: { code?: string; response?: { status?: number } }) {
  if (error.code === 'ERR_CANCELED') return false
  const status = error.response?.status
  return status === undefined || status === 408 || status === 429 || status >= 500
}

export interface XhsSyncTarget {
  cacheType?: string
  jobId?: string
  connectionId?: string
  accountGeneration?: number
}

/** Compare opaque server identifiers; never reconstruct a keyword hash in the UI.
 * Missing metadata remains compatible with an initial read or older server. */
export function matchesXhsSync(detail: XhsSyncTarget, target: XhsSyncTarget) {
  return (['cacheType', 'jobId', 'connectionId', 'accountGeneration'] as const)
    .every(field => detail[field] == null || target[field] == null || detail[field] === target[field])
}

/** Events invalidate local reads, not remote jobs. The owner's scope abort and
 * unmount remove every listener, so reconnecting cannot revive an old workspace. */
export function bindXhsReadWakeups(events: EventTarget, visibility: EventTarget, nodeId: string, request: () => void, isVisible: () => boolean, target?: () => XhsSyncTarget) {
  const onSync = (event: Event) => {
    const detail = (event as CustomEvent).detail
    if (detail?.nodeId === nodeId && (!target || matchesXhsSync(detail, target()))) request()
  }
  const onWake = () => { if (isVisible()) request() }
  events.addEventListener('coworker-xhs-sync', onSync)
  events.addEventListener('coworker-realtime-connected', onWake)
  events.addEventListener('online', onWake)
  visibility.addEventListener('visibilitychange', onWake)
  return () => {
    events.removeEventListener('coworker-xhs-sync', onSync)
    events.removeEventListener('coworker-realtime-connected', onWake)
    events.removeEventListener('online', onWake)
    visibility.removeEventListener('visibilitychange', onWake)
  }
}
