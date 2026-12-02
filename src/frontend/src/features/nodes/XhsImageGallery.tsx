import { useRef, useState } from 'react'
import { xhsGalleryImages } from './xiaohongshuMedia'

/** Mount only the selected image. Browser lazy-loading distance otherwise also
 * fetches off-screen carousel images, competing with the visible preview. */
export default function XhsImageGallery({ images }: { images: unknown }) {
  const choices = xhsGalleryImages(images)
  const identity = JSON.stringify(choices)
  const [selection, setSelection] = useState({ identity, index: 0, full: false, attempt: 0 })
  const touch = useRef<{ x: number; y: number }>()
  if (!choices.length) return null
  const current = selection.identity === identity ? selection : { identity, index: 0, full: false, attempt: 0 }
  const index = Math.min(current.index, choices.length - 1), image = choices[index]
  const select = (next: number) => setSelection({ identity, index: Math.max(0, Math.min(next, choices.length - 1)), full: false, attempt: 0 })
  const source = current.full ? image.full : image.preview
  return <section className="xhs-image-gallery" aria-label="笔记图片浏览" tabIndex={0} onKeyDown={event => {
    if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
      event.preventDefault(); select(index + (event.key === 'ArrowLeft' ? -1 : 1))
    }
  }}>
    <div className="xhs-gallery-frame" onTouchStart={event => {
      const point = event.touches[0]; touch.current = event.touches.length === 1 ? { x: point.clientX, y: point.clientY } : undefined
    }} onTouchCancel={() => { touch.current = undefined }} onTouchEnd={event => {
      const start = touch.current, end = event.changedTouches[0]; touch.current = undefined
      if (start && end && Math.abs(end.clientX - start.x) > 50 && Math.abs(end.clientX - start.x) > Math.abs(end.clientY - start.y))
        select(index + (end.clientX < start.x ? 1 : -1))
    }}>
      <GalleryPhoto key={JSON.stringify([source, current.attempt])} src={source} index={index}
        retry={() => setSelection({ ...current, attempt: current.attempt + 1 })} />
    </div>
    <div className="xhs-gallery-controls">
      <button type="button" aria-label="上一张图片" disabled={index === 0} onClick={() => select(index - 1)}>上一张</button>
      <span aria-live="polite">{index + 1} / {choices.length}</span>
      <button type="button" aria-label="下一张图片" disabled={index === choices.length - 1} onClick={() => select(index + 1)}>下一张</button>
      {image.full !== image.preview && <button type="button" onClick={() => setSelection({ ...current, full: !current.full, attempt: 0 })}>{current.full ? '返回预览图' : '查看高清图'}</button>}
    </div>
  </section>
}

function GalleryPhoto({ src, index, retry }: { src: string; index: number; retry: () => void }) {
  const [state, setState] = useState<'loading' | 'ready' | 'error'>('loading')
  return <>
    <img src={src} alt={`笔记图片，第 ${index + 1} 张`} referrerPolicy="no-referrer" loading="eager" fetchPriority="high" decoding="async"
      data-xhs-image-state={state} onLoad={() => setState('ready')} onError={() => setState('error')} />
    {state === 'loading' && <div className="xhs-gallery-message" role="status">正在加载图片…</div>}
    {state === 'error' && <div className="xhs-gallery-message" role="alert"><span>图片暂时无法加载，正文仍可阅读</span><button type="button" onClick={retry}>重试图片</button></div>}
  </>
}
