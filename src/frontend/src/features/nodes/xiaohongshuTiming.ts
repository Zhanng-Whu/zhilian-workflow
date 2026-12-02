import { useEffect, useRef, useState, type RefObject } from 'react'
import type { XiaohongshuSyncMetadata } from '../../shared/types'

/** Completion requires actual response content and decoded visible images, followed by two paint frames.
 * Local Performance Timeline only: no account, query, note text, image URL, or credential is recorded. */
export function useXhsContentTiming(container: RefObject<HTMLElement>, currentKey: string, contentReady: boolean, metadata?: XiaohongshuSyncMetadata | null) {
  const [request, setRequest] = useState<{ id: number; start: number; key: string; action: string; previousSyncedAt?: string } | null>(null)
  const nextId = useRef(0), completed = useRef(0)
  const start = (action: string, key: string) => setRequest({ id: ++nextId.current, start: performance.now(), key, action, previousSyncedAt: metadata?.lastSyncedAt })
  useEffect(() => {
    if (!request || completed.current === request.id) return
    let active = true, firstFrame = 0, secondFrame = 0
    const complete = (outcome: string, imageCount: number) => {
      if (!active || completed.current === request.id) return
      completed.current = request.id
      const detail = { action: request.action, outcome, imageCount, cache: metadata?.stale ? 'stale' : metadata?.lastSyncedAt ? 'available' : 'unknown', queueMillis: metadata?.queueMillis, remoteMillis: metadata?.remoteMillis }
      performance.measure('cowoker:xhs:content-visible', { start: request.start, end: performance.now(), detail })
      const entries = performance.getEntriesByName('cowoker:xhs:content-visible')
      // Sanitized DOM diagnostic snapshot supports read-only browser acceptance tools.
      // No query, URL, account identifier or credential is included.
      document.documentElement.dataset.xhsContentTimings = JSON.stringify(entries.slice(-50).map(entry => ({ duration: entry.duration, ...(entry as PerformanceMeasure).detail })))
      // Bounded browser memory. Export through DevTools or the read-only benchmark collector.
      if (entries.length > 200) performance.clearMeasures('cowoker:xhs:content-visible')
      window.dispatchEvent(new CustomEvent('coworker-xhs-content-visible', { detail: { ...detail, duration: performance.now() - request.start } }))
    }
    const timeout = setTimeout(() => complete('timeout', 0), Math.max(0, 90_000 - (performance.now() - request.start)))
    const root = container.current
    const freshEnough = !request.action.startsWith('refresh-') || (!!metadata?.lastSyncedAt && metadata.lastSyncedAt !== request.previousSyncedAt && metadata.syncStatus === 'READY')
    if (root && currentKey === request.key && contentReady && freshEnough) {
      const bounds = root.getBoundingClientRect()
      const images = Array.from(root.querySelectorAll('img')).filter(img => {
        const box = img.getBoundingClientRect()
        return box.width > 0 && box.height > 0 && box.bottom > Math.max(0, bounds.top) && box.top < Math.min(window.innerHeight, bounds.bottom) && box.right > Math.max(0, bounds.left) && box.left < Math.min(window.innerWidth, bounds.right)
      })
      void Promise.all(images.map(img => img.decode().then(() => img.naturalWidth > 0, () => false))).then(results => {
        if (!active) return
        firstFrame = requestAnimationFrame(() => { secondFrame = requestAnimationFrame(() => complete(results.every(Boolean) ? 'complete' : 'image-error', images.length)) })
      })
    }
    return () => { active = false; clearTimeout(timeout); cancelAnimationFrame(firstFrame); cancelAnimationFrame(secondFrame) }
  }, [request, currentKey, contentReady, metadata?.lastSyncedAt, metadata?.stale, metadata?.queueMillis, metadata?.remoteMillis, container])
  return start
}
