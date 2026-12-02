import { useCallback, useRef, useState } from 'react'

export function useCanvasToast() {
  const [toast, setToast] = useState<string | null>(null)
  const toastTimer = useRef<ReturnType<typeof setTimeout>>()

  const showToast = useCallback((msg: string) => {
    clearTimeout(toastTimer.current)
    setToast(null)
    requestAnimationFrame(() => {
      setToast(msg)
      toastTimer.current = setTimeout(() => setToast(null), 2000)
    })
  }, [])

  return { toast, showToast }
}
