import { createSnapshotRefresh } from '../../shared/lib/snapshotRefresh'

/** Publications and replies form one view. Cancel both on identity change and
 * cancel the sibling on failure so a failed pair cannot overlap the next read. */
export function createXhsReviewMonitor<P, R>(options: {
  publications: (signal: AbortSignal) => Promise<P>
  replies: (signal: AbortSignal) => Promise<R>
  apply: (value: { publications: P; replies: R }) => void
  error: (error: unknown) => void
  loading: () => void
  signal: AbortSignal
  events: EventTarget
  visibility: EventTarget
  visible: () => boolean
  interval?: number
}) {
  const lifetime = new AbortController()
  const stopRequests = () => lifetime.abort()
  options.signal.addEventListener('abort', stopRequests, { once: true })
  if (options.signal.aborted) lifetime.abort()
  const reader = createSnapshotRefresh({ ...options, signal: lifetime.signal,
    // No publication event contract yet: visibility, reconnect and polling repair changes.
    eventNames: ['coworker-realtime-connected', 'online'], interval: options.interval ?? 5000,
    read: async () => {
      const pair = new AbortController()
      const cancel = () => pair.abort()
      lifetime.signal.addEventListener('abort', cancel, { once: true })
      if (lifetime.signal.aborted) cancel()
      options.loading()
      try {
        const [publications, replies] = await Promise.all([options.publications(pair.signal), options.replies(pair.signal)])
        return { publications, replies }
      } finally {
        pair.abort()
        lifetime.signal.removeEventListener('abort', cancel)
      }
    },
  })
  return { refresh: reader.refresh, stop: () => {
    options.signal.removeEventListener('abort', stopRequests)
    reader.stop(); lifetime.abort()
  } }
}

export function reviewAccessDenied(error: { response?: { status?: number } }) {
  return [401, 403, 404].includes(error.response?.status || 0)
}
