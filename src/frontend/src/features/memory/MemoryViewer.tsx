import React, { useEffect, useState, useRef } from 'react'
import type { NodeMemory } from '../../shared/types'
import { nodeApi } from '../../shared/api/client'
import MarkdownRenderer from '../../shared/ui/MarkdownRenderer'

interface Props {
  nodeId: string
}

type MemoryTab = 'MEMORY.md' | 'TASKS.md' | 'DECISIONS.md'

export default function MemoryViewer({ nodeId }: Props) {
  const [memoryState, setMemory] = useState<NodeMemory | null>(null)
  const [memoryNode, setMemoryNode] = useState(nodeId)
  const memory = memoryNode === nodeId ? memoryState : null
  const [tab, setTab] = useState<MemoryTab>('MEMORY.md')
  const [error, setError] = useState<string | null>(null)
  const currentNode = useRef(nodeId)
  const sequence = useRef(0)
  currentNode.current = nodeId

  const refresh = () => {
    const request = ++sequence.current
    return nodeApi.getMemory(nodeId)
    .then(result => {
      if (currentNode.current !== nodeId || sequence.current !== request) return
      setMemoryNode(nodeId)
      setMemory(result)
      setError(null)
    })
    .catch((e: any) => {
      if (currentNode.current !== nodeId || sequence.current !== request) return
      setMemory(null)
      setError(e.response?.data?.error || '记忆加载失败')
    })
  }

  useEffect(() => {
    setMemory(null); setError(null); refresh()
    const interval = setInterval(() => { if(document.visibilityState==='visible')refresh() }, 5000)
    return () => { sequence.current++; clearInterval(interval) }
  }, [nodeId])

  const content = memory ? readableMemoryContent(memory.files?.[tab], tab) : '加载中...'

  return (
    <div style={rootStyle}>
      <div style={tabsStyle}>
        {(['MEMORY.md', 'TASKS.md', 'DECISIONS.md'] as MemoryTab[]).map(item => (
          <button
            key={item}
            type="button"
            onClick={() => setTab(item)}
            style={tabButtonStyle(tab === item)}
          >
            {item.replace('.md', '')}
          </button>
        ))}
        <button type="button" onClick={refresh} style={refreshStyle}>刷新</button>
      </div>

      {error && <p style={errorStyle}>{error}</p>}

      <div style={markdownBoxStyle}>
        <MarkdownRenderer text={content} />
      </div>

      <section style={sectionStyle}>
        <h3 style={sectionTitleStyle}>最近运行</h3>
        {memory && memory.recentRuns.length > 0 ? memory.recentRuns.slice(0, 8).map(run => (
          <div key={run.id} style={rowStyle}>
            <span style={statusStyle(run.status)}>{run.status}</span>
            <span>R{run.roundNumber}</span>
            <span style={monoStyle}>{run.taskId ? run.taskId.slice(0, 8) : 'no-task'}</span>
            <span style={{ marginLeft: 'auto' }}>{formatTime(run.startedAt)}</span>
          </div>
        )) : <p style={emptyStyle}>暂无运行记录</p>}
      </section>

      <section style={sectionStyle}>
        <h3 style={sectionTitleStyle}>记忆事实</h3>
        {memory && memory.facts.length > 0 ? memory.facts.slice(0, 12).map(fact => (
          <div key={fact.id} style={factStyle}>
            <span style={factTypeStyle}>{fact.factType}</span>
            <span>{fact.content}</span>
          </div>
        )) : <p style={emptyStyle}>暂无固化记忆</p>}
      </section>
    </div>
  )
}

function formatTime(value?: string) {
  if (!value) return ''
  return new Date(value).toLocaleTimeString('zh', { hour: '2-digit', minute: '2-digit', second: '2-digit' })
}

const rootStyle: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 10,
  height: '100%',
}

const tabsStyle: React.CSSProperties = {
  display: 'flex',
  gap: 6,
  alignItems: 'center',
}

function tabButtonStyle(active: boolean): React.CSSProperties {
  return {
    background: active ? "var(--primary)" : "var(--surface)",
    color: active ? "var(--text)" : "var(--primary)",
    border: active ? "1px solid var(--primary-border)" : "1px solid var(--border)",
    borderRadius: 6,
    padding: '5px 8px',
    fontSize: 11,
    fontWeight: 700,
  }
}

const refreshStyle: React.CSSProperties = {
  marginLeft: 'auto',
  background: "var(--page)",
  color: "var(--primary)",
  borderRadius: 6,
  padding: '5px 8px',
  fontSize: 11,
}

const markdownBoxStyle: React.CSSProperties = {
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 8,
  padding: 12,
  minHeight: 120,
  maxHeight: 280,
  overflow: 'auto',
}

const sectionStyle: React.CSSProperties = {
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 8,
  padding: 10,
}

const sectionTitleStyle: React.CSSProperties = {
  marginBottom: 8,
  fontSize: 12,
  color: "var(--primary)",
  fontWeight: 700,
}

const rowStyle: React.CSSProperties = {
  display: 'flex',
  alignItems: 'center',
  gap: 8,
  padding: '6px 0',
  borderTop: "1px solid var(--border)",
  fontSize: 11,
  color: "var(--primary)",
}

function statusStyle(status: string): React.CSSProperties {
  const color = status === 'SUCCESS' ? '#16a34a' : status === 'FAILED' ? '#dc2626' : '#2563eb'
  return {
    color,
    background: color + '18',
    borderRadius: 4,
    padding: '1px 5px',
    fontWeight: 700,
  }
}

const monoStyle: React.CSSProperties = {
  fontFamily: 'monospace',
  color: "var(--primary)",
}

const factStyle: React.CSSProperties = {
  display: 'flex',
  gap: 8,
  alignItems: 'flex-start',
  padding: '6px 0',
  borderTop: "1px solid var(--border)",
  fontSize: 11,
  lineHeight: 1.45,
  color: "var(--primary)",
}

const factTypeStyle: React.CSSProperties = {
  flexShrink: 0,
  color: "var(--primary)",
  background: "var(--page)",
  borderRadius: 4,
  padding: '1px 5px',
  fontWeight: 700,
}

const emptyStyle: React.CSSProperties = {
  fontSize: 12,
  color: "var(--muted)",
  padding: 8,
}

const errorStyle: React.CSSProperties = {
  margin: 0,
  padding: '8px 10px',
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 6,
  color: "var(--danger)",
  fontSize: 12,
}

function readableMemoryContent(content: string | undefined, tab: MemoryTab) {
  if (content && content.trim()) return content
  const title = tab.replace('.md', '')
  return `# ${title}\n\n- 暂无可显示内容。系统会在节点运行、收发消息或收到审批反馈后自动重建这里。`
}
