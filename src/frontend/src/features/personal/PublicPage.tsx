import { useEffect, useState } from 'react'
import { personalApi, errorText } from './api'
import { ContentView } from './ContentView'
import type { PublishedPage } from './types'
import './personal.css'

export function PublicPage({ slug }: { slug: string }) {
  const [page, setPage] = useState<PublishedPage | null>(null), [error, setError] = useState('')
  useEffect(() => {
    let active = true
    const load = () => { void personalApi.publicPage(slug).then(value => { if (active) { setPage(value); setError('') } }).catch(e => { if (active) { setPage(null); setError(errorText(e)) } }) }
    setPage(null); setError(''); load()
    // Permission withdrawal, friend removal and blocking take effect without a permanent client cache.
    const timer = window.setInterval(load, 15000)
    window.addEventListener('focus', load)
    return () => { active = false; clearInterval(timer); window.removeEventListener('focus', load) }
  }, [slug])
  return <main className="personal-public"><a href="/" className="personal-wordmark">智协 · 个人展示</a>{error ? <section className="personal-empty" role="alert"><h1>页面暂不可访问</h1><p>{error}</p><a href="/">登录或返回个人中心</a></section> : page ? <><header><span className="personal-eyebrow">PERSONAL PAGE</span><h1>{page.title}</h1></header><ContentView blocks={page.blocks} slug={slug} /><footer>发布于 {new Date(page.publishedAt).toLocaleString()} · 版本 {page.publishedVersion}</footer></> : <p role="status">正在加载页面…</p>}</main>
}
export default PublicPage
