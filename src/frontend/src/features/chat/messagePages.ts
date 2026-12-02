import type { Message } from '../../shared/types'
export interface MessagePage { items: Message[]; nextCursor: string | null; hasMore: boolean }
export interface MessageWindow extends MessagePage { pendingLatest: MessagePage | null }
export const emptyMessageWindow = (): MessageWindow => ({ items: [], nextCursor: null, hasMore: false, pendingLatest: null })
export function compareMessages(a: Message, b: Message) {
  const at = a.createdAt || '1970-01-01T00:00:00', bt = b.createdAt || '1970-01-01T00:00:00'
  return at < bt ? -1 : at > bt ? 1 : a.id < b.id ? -1 : a.id > b.id ? 1 : 0
}
function unique(items: Message[]) { return [...new Map(items.map(item => [item.id, item])).values()].sort(compareMessages) }
export function replaceMessagePage(page: MessagePage): MessageWindow { return { ...page, items: unique(page.items), pendingLatest: null } }
export function mergeLatestMessages(current: MessageWindow, page: MessagePage): MessageWindow {
  if (!current.items.length || !page.items.length) return replaceMessagePage(page)
  const ids = new Set(current.items.map(item => item.id))
  // A gap after a long disconnect is not a contiguous history. Preserve the
  // user's current reading position and offer a deliberate jump to the new head.
  if (!page.items.some(item => ids.has(item.id))) return { ...current, pendingLatest: page }
  const oldest = page.items[0]
  const items = unique([...current.items.filter(item => compareMessages(item, oldest) < 0), ...page.items])
  const extendsHistory = compareMessages(oldest, current.items[0]) < 0
  return { items, nextCursor: extendsHistory ? page.nextCursor : current.nextCursor, hasMore: extendsHistory ? page.hasMore : current.hasMore, pendingLatest: null }
}
export function mergeOlderMessages(current: MessageWindow, page: MessagePage, requestedCursor: string): MessageWindow {
  if (current.nextCursor !== requestedCursor) return current
  return { ...current, items: unique([...page.items, ...current.items]), nextCursor: page.nextCursor, hasMore: page.hasMore }
}
