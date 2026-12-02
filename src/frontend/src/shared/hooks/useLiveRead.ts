import { useEffect, useRef } from 'react'
import { getRequestScope } from '../api/scope'
import { createLiveSnapshot } from '../lib/liveSnapshot'

export function useLiveRead<T>(read: () => Promise<T>, apply: (value: T) => void, error: (error: any) => void, enabled = true) {
  const callbacks = useRef({ read, apply, error })
  callbacks.current = { read, apply, error }
  useEffect(() => {
    if (!enabled) return
    return createLiveSnapshot({
      read: () => callbacks.current.read(), apply: value => callbacks.current.apply(value), error: error => callbacks.current.error(error),
      signal: getRequestScope().signal, events: window, visibility: document, visible: () => !document.hidden,
    })
  }, [enabled])
}
