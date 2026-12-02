import { Component, lazy, Suspense, type ReactNode } from 'react'

const HighlightedCode = lazy(() => import('./HighlightedCode'))
class PlainCodeOnError extends Component<{ children: ReactNode; fallback: ReactNode }, { failed: boolean }> {
  state = { failed: false }
  static getDerivedStateFromError() { return { failed: true } }
  render() { return this.state.failed ? this.props.fallback : this.props.children }
}

export default function CodeBlock({ code, language }: { code: string; language: string }) {
  const plain = <pre style={{ overflowX: 'auto', padding: 12, borderRadius: 8, background: 'var(--surface)', color: 'var(--text)', fontSize: 12, margin: 0 }}><code>{code}</code></pre>
  return <PlainCodeOnError fallback={plain}><Suspense fallback={plain}><HighlightedCode code={code} language={language} /></Suspense></PlainCodeOnError>
}
