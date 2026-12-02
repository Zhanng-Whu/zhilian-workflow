/** One read at a time, with one queued batch for invalidations during a read.
 * A caller after a mutation waits for a read started after that call. */
export function createSnapshotRefresh<T>(options: {
  read: () => Promise<T>
  apply: (value: T) => void
  error: (error: unknown) => void
  signal: AbortSignal
  events: EventTarget
  eventNames: string[]
  visibility: EventTarget
  visible: () => boolean
  interval?: number
}) {
  type Waiter = { resolve: (value: T) => void; reject: (error: unknown) => void }
  let active = !options.signal.aborted, running = false, scheduled = false, queued = false, failures = 0
  let pending: Waiter[] = [], current: Waiter[] = []
  let timer: ReturnType<typeof setTimeout> | undefined
  const cancelled = () => Object.assign(new Error('面板已关闭或组织已切换'), { code: 'ERR_CANCELED' })
  const interval = options.interval ?? 10_000
  const schedule = () => {
    if (!active || running || scheduled) return
    scheduled = true
    queueMicrotask(() => { scheduled = false; if (active && queued) void drain() })
  }
  const refresh = () => {
    if (!active) return Promise.reject<T>(cancelled())
    clearTimeout(timer)
    const result = new Promise<T>((resolve, reject) => pending.push({ resolve, reject }))
    queued = true
    schedule()
    return result
  }
  // Notifications need one invalidation bit, not a Promise per event. Keep
  // caller waiters only for explicit refresh() operations that await a result.
  const wake = () => {
    if (!active || !options.visible()) return
    clearTimeout(timer); queued = true; schedule()
  }
  const drain = async () => {
    running = true; queued = false; current = pending; pending = []
    let poll = true
    try {
      const value = await options.read()
      if (!active) return
      // A notification/mutation arriving during this read invalidates its result.
      // Carry all callers forward to the single queued read; an old snapshot
      // must not briefly restore a stopped node or a deleted board item.
      if (queued) {
        pending = [...current, ...pending]
        current = []
        return
      }
      options.apply(value); failures = 0
      current.forEach(waiter => waiter.resolve(value))
    } catch (error: any) {
      if (!active) return
      const status = error?.response?.status
      poll = error?.code !== 'ERR_CANCELED' && !(status >= 400 && status < 500 && status !== 408 && status !== 429)
      if (error?.code !== 'ERR_CANCELED') options.error(error)
      current.forEach(waiter => waiter.reject(error))
      if (!poll) { pending.forEach(waiter => waiter.reject(error)); pending = []; queued = false }
      failures++
    } finally {
      current = []; running = false
      if (active) {
        if (queued) schedule()
        else if (poll && options.visible()) timer = setTimeout(wake, Math.min(30_000, interval * 2 ** Math.min(Math.max(0, failures - 1), 5)))
      }
    }
  }
  const stop = () => {
    active = false; queued = false; clearTimeout(timer)
    const error = cancelled()
    ;[...pending, ...current].forEach(waiter => waiter.reject(error)); pending = []; current = []
    options.eventNames.forEach(name => options.events.removeEventListener(name, wake))
    options.visibility.removeEventListener('visibilitychange', wake)
    options.signal.removeEventListener('abort', stop)
  }
  if (active) {
    options.eventNames.forEach(name => options.events.addEventListener(name, wake))
    options.visibility.addEventListener('visibilitychange', wake)
    options.signal.addEventListener('abort', stop, { once: true })
    wake()
  }
  return { refresh, stop }
}
