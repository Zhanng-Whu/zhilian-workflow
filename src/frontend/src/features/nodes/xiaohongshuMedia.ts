/** Connector image URLs may use HTTP; HTTPS avoids insecure-content blocking
 * when the workspace is served securely. Only image transport is changed. */
export function xhsImageUrl(value: unknown): string {
  if (typeof value !== 'string' || !value) return ''
  try {
    const url = new URL(value)
    if (url.protocol !== 'http:' && url.protocol !== 'https:') return ''
    if (url.username || url.password) return ''
    if (url.protocol === 'http:') url.protocol = 'https:'
    return url.toString()
  } catch { return '' }
}

export interface XhsGalleryImage { preview: string; full: string }
/** Validate each candidate separately: a malformed preferred URL must not hide a usable fallback. */
export function xhsGalleryImages(value: unknown): XhsGalleryImage[] {
  if (!Array.isArray(value)) return []
  return value.flatMap(item => {
    if (!item || typeof item !== 'object') return []
    const preview = xhsImageUrl(item.urlPre), full = xhsImageUrl(item.urlDefault), fallback = xhsImageUrl(item.url)
    const visible = preview || full || fallback
    return visible ? [{ preview: visible, full: full || fallback || preview }] : []
  })
}
