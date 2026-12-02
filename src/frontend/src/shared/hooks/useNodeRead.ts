import { useEffect, useState } from 'react'
import { getRequestScope } from '../api/scope'
import { createLiveSnapshot } from '../lib/liveSnapshot'

/** Read the visible node section only; retain its last result during refreshes. */
export function useNodeRead<T>(nodeId: string, enabled: boolean, read: (id: string, signal?: AbortSignal) => Promise<T>, failure: string) {
  const key = JSON.stringify([getRequestScope().generation, nodeId])
  const [state, setState] = useState<{ key: string; data: T | null; loading: boolean; error: string }>()
  useEffect(() => {
    if (!enabled) return
    setState(previous => ({ key, data: previous?.key === key ? previous.data : null, loading: true, error: '' }))
    return createLiveSnapshot({
      read: signal => read(nodeId, signal),
      apply: data => setState({ key, data, loading: false, error: '' }),
      error: (error: any) => setState(previous => ({ key,
        data: previous?.key === key && error.response?.status !== 403 ? previous.data : null,
        loading: false, error: error.response?.data?.error || failure,
      })),
      signal: getRequestScope().signal, events: window, visibility: document, visible: () => !document.hidden,
      nodeId, activityEvents: ['coworker-node-activity', 'coworker-node-state'],
    })
  }, [key, enabled, nodeId, read, failure])
  return state?.key === key ? state : { data: null, loading: enabled, error: '' }
}
