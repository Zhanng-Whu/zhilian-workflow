/** Coalesces invalidations without losing an event delivered during a cache read.
 * Visibility pauses network reads, while preserving refresh intent for resumption. */
export type ReadLoopResult = boolean | 'retry'

export function createReadLoop(read: (refresh: boolean) => Promise<ReadLoopResult>, visible: () => boolean, interval = 2500) {
  let stopped = false, running = false, pending = false, force = false
  let failures = 0
  let timer: ReturnType<typeof setTimeout> | undefined
  const request = (refresh = false) => {
    if (stopped) return
    pending = true; force ||= refresh; clearTimeout(timer)
    if (!running && visible()) void drain()
  }
  const drain = async () => {
    running = true
    let poll: ReadLoopResult = false
    try {
      while (!stopped && pending && visible()) {
        const refresh = force
        pending = false; force = false
        poll = await read(refresh)
        failures = poll === 'retry' ? failures + 1 : 0
      }
    } finally {
      running = false
      // Retry only the cache read, never replay a forced remote refresh after an
      // ambiguous HTTP failure. Reconnection events can wake this backoff early.
      const delay = poll === 'retry' ? Math.min(30_000, interval * 2 ** Math.min(failures - 1, 5)) : interval
      if (!stopped && visible() && (pending || poll)) timer = setTimeout(() => request(), pending ? 0 : delay)
    }
  }
  return { request, stop: () => { stopped = true; clearTimeout(timer) } }
}
