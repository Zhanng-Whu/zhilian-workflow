const cancelled = () => Object.assign(new Error('读取已取消'), { code: 'ERR_CANCELED' })

/** Coalesce reads without allowing one consumer to abort another consumer's work. */
export function createSharedReads() {
  type Entry = { controller: AbortController; promise: Promise<unknown>; consumers: Set<() => void>; settled: boolean }
  const entries = new Map<string, Entry>()
  return {
    read<T>(key: string, signal: AbortSignal, fetcher: (signal: AbortSignal) => Promise<T>): Promise<T> {
      if (signal.aborted) return Promise.reject(cancelled())
      let entry = entries.get(key)
      if (!entry) {
        const controller = new AbortController()
        entry = { controller, consumers: new Set(), settled: false,
          promise: Promise.resolve().then(() => { if (controller.signal.aborted) throw cancelled(); return fetcher(controller.signal) }) }
        entries.set(key, entry)
        const created = entry
        const settled = () => { created.settled = true; if (entries.get(key) === created) entries.delete(key) }
        created.promise.then(settled, settled)
      }
      const shared = entry
      return new Promise<T>((resolve, reject) => {
        let finished = false
        const finish = (ok: boolean, value: unknown) => {
          if (finished) return
          finished = true; signal.removeEventListener('abort', stop); shared.consumers.delete(stop)
          if (!shared.settled && shared.consumers.size === 0) {
            if (entries.get(key) === shared) entries.delete(key)
            shared.controller.abort()
          }
          if (ok) resolve(value as T); else reject(value)
        }
        const stop = () => finish(false, cancelled())
        shared.consumers.add(stop); signal.addEventListener('abort', stop, { once: true })
        shared.promise.then(value => finish(true, value), error => finish(false, error))
      })
    },
    clear(prefix = '') {
      for (const [key, entry] of entries) if (key.startsWith(prefix)) {
        entries.delete(key)
        for (const stop of [...entry.consumers]) stop()
        entry.controller.abort()
      }
    },
  }
}
