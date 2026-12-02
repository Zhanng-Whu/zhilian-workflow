import { useEffect, useState } from 'react'
import { personalApi } from './api'
import type { ContentBlock } from './types'

export function PersonalImage({ path, alt = '' }: { path?: string | null; alt?: string }) {
  const [src, setSrc] = useState(''), [failed, setFailed] = useState(false)
  useEffect(() => {
    let active = true, objectUrl = ''
    setSrc(''); setFailed(false)
    if (path) void personalApi.image(path).then(blob => { if (active) { objectUrl = URL.createObjectURL(blob); setSrc(objectUrl) } }).catch(() => { if (active) setFailed(true) })
    return () => { active = false; if (objectUrl) URL.revokeObjectURL(objectUrl) }
  }, [path])
  if (!path) return null
  return src ? <img src={src} alt={alt} loading="lazy" referrerPolicy="no-referrer" /> : <span className="personal-image-placeholder">{failed ? '图片暂不可用' : '图片加载中…'}</span>
}
export function ContentView({ blocks, slug }: { blocks: ContentBlock[]; slug?: string }) {
  const path = (assetId: string) => slug ? `/api/public/pages/${encodeURIComponent(slug)}/assets/${encodeURIComponent(assetId)}` : `/api/personal/assets/${encodeURIComponent(assetId)}`
  return <div className="personal-content">{blocks.map((block, index) => {
    if (block.type === 'TEXT') return <p key={index}>{block.text}</p>
    if (block.type === 'IMAGE') return <figure key={index}><PersonalImage path={block.assetId ? path(block.assetId) : undefined} alt={block.alt} />{block.alt && <figcaption>{block.alt}</figcaption>}</figure>
    if (block.type === 'LINK') return <p key={index}><a href={safeHref(block.url)} target="_blank" rel="noopener noreferrer">{block.label || block.url} ↗</a></p>
    if (block.type === 'WORK') return <article className="personal-work" key={index}>{block.assetId && <PersonalImage path={path(block.assetId)} alt={block.title} />}<h3>{block.title}</h3><p>{block.text}</p>{block.url && <a href={safeHref(block.url)} target="_blank" rel="noopener noreferrer">查看作品 ↗</a>}</article>
    return null
  })}</div>
}
// Escaped React text everywhere; even local, unsaved previews never receive executable hrefs.
function safeHref(value: string) { try { const u = new URL(value); return u.protocol === 'https:' && !u.username && !u.password && !u.search && !u.hash ? value : undefined } catch { return undefined } }
