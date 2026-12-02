import { createReadLoop } from './readLoop'

/** Serialize snapshots so an older HTTP reply cannot overwrite a newer one.
 * Events received during a read trigger one follow-up; polling repairs missed events. */
export function createLiveSnapshot<T>(options: {
  read: (signal: AbortSignal) => Promise<T>
  apply: (value: T) => void
  error: (error: unknown) => void
  signal: AbortSignal
  events: EventTarget
  visibility: EventTarget
  visible: () => boolean
  nodeId?: string
  activityEvents?: string[]
  interval?: number
}) {
  let active = !options.signal.aborted
  const request = new AbortController()
  const loop = createReadLoop(async () => {
    if (!active) return false
    try {
      const value = await options.read(request.signal)
      if (active) options.apply(value)
      return active
    } catch (error: any) {
      if (!active || error?.code === 'ERR_CANCELED') return false
      options.error(error)
      const status = error?.response?.status
      return status && status >= 400 && status < 500 && status !== 408 && status !== 429 ? false : 'retry'
    }
  }, options.visible, options.interval ?? 10_000)
  const wake = (event?: Event) => {
    const nodeIds = (event as CustomEvent<{ nodeIds?: string[] }> | undefined)?.detail?.nodeIds
    if (options.nodeId && Array.isArray(nodeIds) && nodeIds.length && !nodeIds.includes(options.nodeId)) return
    if (active && options.visible()) loop.request()
  }
  const names = [...new Set([...(options.activityEvents ?? ['coworker-node-activity']), 'coworker-realtime-connected', 'online'])]
  const stop = () => {
    active = false; loop.stop(); request.abort()
    names.forEach(name => options.events.removeEventListener(name, wake))
    options.visibility.removeEventListener('visibilitychange', wake)
    options.signal.removeEventListener('abort', stop)
  }
  if (active) {
    names.forEach(name => options.events.addEventListener(name, wake))
    options.visibility.addEventListener('visibilitychange', wake)
    options.signal.addEventListener('abort', stop, { once: true })
    wake()
  }
  return stop
}
