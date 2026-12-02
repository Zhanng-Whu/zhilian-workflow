import { useLayoutEffect, useRef } from 'react'
import type { Message } from '../../shared/types'

/** Loading older messages preserves the visible anchor; new arrivals follow only
 * when the reader was already at the bottom. */
export function useMessageScroll(messages: Message[], key: string) {
  const ref = useRef<HTMLDivElement>(null)
  const previous = useRef({ key: '', first: '', last: '', height: 0, top: 0, follow: true })
  const onScroll = () => {
    const pane = ref.current; if (!pane) return
    previous.current.top = pane.scrollTop; previous.current.height = pane.scrollHeight
    previous.current.follow = pane.scrollHeight - pane.scrollTop - pane.clientHeight < 48
  }
  useLayoutEffect(() => {
    const pane = ref.current; if (!pane) return
    const old = previous.current, first = messages[0]?.id || '', last = messages[messages.length - 1]?.id || ''
    if (old.key !== key || (!old.last && last)) pane.scrollTop = pane.scrollHeight
    else if (first !== old.first && last === old.last) pane.scrollTop = old.top + pane.scrollHeight - old.height
    else if (last !== old.last && old.follow) pane.scrollTop = pane.scrollHeight
    previous.current = { key, first, last, top: pane.scrollTop, height: pane.scrollHeight, follow: pane.scrollHeight - pane.scrollTop - pane.clientHeight < 48 }
  }, [messages, key])
  return { ref, onScroll }
}
