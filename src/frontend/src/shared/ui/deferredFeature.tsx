import { Component, lazy, Suspense, useMemo, useState, type ComponentType, type ReactNode } from 'react'

class FeatureBoundary extends Component<{ children: ReactNode; retry: () => void; chrome?: ReactNode }, { failed: boolean }> {
  state = { failed: false }
  static getDerivedStateFromError() { return { failed: true } }
  render() {
    if (!this.state.failed) return this.props.children
    return <>{this.props.chrome}<div role="alert" className="feature-loading"><p>该功能暂时无法打开，请检查网络后重试。</p>
      <button onClick={this.props.retry}>重试打开</button>
      <details><summary>仍无法打开？</summary><p>更新应用后可能需要重新加载。请先保存其他页面中尚未提交的内容。</p><button onClick={() => window.location.reload()}>重新加载应用</button></details>
    </div></>
  }
}

/** A module is fetched only when its feature is rendered. Keep navigation and
 * sibling editors outside this boundary; no automatic page reload on failure. */
export function deferredFeature<P extends object>(load: () => Promise<{ default: ComponentType<P> }>, label = '正在打开…', chrome?: (props: P) => ReactNode) {
  const Initial = lazy(load)
  return function DeferredFeature(props: P) {
    const [attempt, setAttempt] = useState(0)
    const Feature = useMemo(() => attempt === 0 ? Initial : lazy(load), [attempt]) as unknown as ComponentType<P>
    return <FeatureBoundary key={attempt} retry={() => setAttempt(value => value + 1)} chrome={chrome?.(props)}>
      <Suspense fallback={<>{chrome?.(props)}<div role="status" className="feature-loading">{label}</div></>}><Feature {...props} /></Suspense>
    </FeatureBoundary>
  }
}
