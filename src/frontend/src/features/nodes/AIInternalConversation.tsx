import React, { useMemo } from 'react'
import type { AINode, Message, NodeMemory } from '../../shared/types'
import MarkdownRenderer from '../../shared/ui/MarkdownRenderer'

interface Props {
  node: AINode
  messages: Message[]
  memory: NodeMemory | null
  error: string
  loading: boolean
}

export default function AIInternalConversation({ node, messages, memory, error, loading }: Props) {
  const runs = useMemo(
    () => [...(memory?.recentRuns || [])]
      .sort((a, b) => new Date(b.startedAt).getTime() - new Date(a.startedAt).getTime()),
    [memory],
  )
  const messageMap = useMemo(() => new Map(messages.map(message => [message.id, message])), [messages])
  const snapshotMap = useMemo(
    () => new Map((memory?.recentSnapshots || []).map(snapshot => [snapshot.id, snapshot])),
    [memory],
  )
  const activeRun = runs.find(run => run.status === 'RUNNING')

  return (
    <section className="ai-panel-view ai-internal-view" aria-label={`${node.name} 的内部思考`}>
      <header className="ai-panel-view-header">
        <div>
          <span>REASONING TRACE</span>
          <h3>内部思考</h3>
          <p>按运行轮次检查此 AI 的理解、证据、假设、修正与决策</p>
        </div>
        <strong>{runs.length}</strong>
      </header>

      <div className="ai-internal-notice">
        {activeRun
          ? `R${activeRun.roundNumber} 正在运行。AI 写入新的思考检查点后，这里的轨迹会自动更新。`
          : '这里展示 AI 显式写入当前运行的结构化自审检查点，不是节点间对话；模型未公开的隐藏推理无法读取。'}
      </div>

      {error && <div className="ai-panel-empty is-error">{error}</div>}
      {loading && !memory && <div className="ai-panel-empty">正在加载内部思考...</div>}
      {!loading && !error && runs.length === 0 && <div className="ai-panel-empty">此 AI 暂无运行记录</div>}

      {runs.length > 0 && (
        <div className="ai-reasoning-runs">
          {runs.map(run => {
            const trigger = run.triggerMessageId ? messageMap.get(run.triggerMessageId) : undefined
            const snapshot = run.contextSnapshotId ? snapshotMap.get(run.contextSnapshotId) : undefined
            const thinking = run.thinkingContent?.trim()
            const running = run.status === 'RUNNING'
            return (
              <article key={run.id} className="ai-reasoning-run" data-active={running || undefined}>
                <header className="ai-reasoning-run-header">
                  <div>
                    <span className="ai-run-status" data-status={run.status}>{runStatusLabel(run.status)}</span>
                    <strong>R{run.roundNumber}</strong>
                  </div>
                  <time>{formatDate(run.startedAt)}</time>
                </header>

                <div className="ai-reasoning-meta">
                  <span>运行 {run.id.slice(0, 8)}</span>
                  <span>{run.taskId ? `任务 ${run.taskId.slice(0, 8)}` : '无关联任务'}</span>
                  {run.finishedAt && <span>结束 {formatDate(run.finishedAt)}</span>}
                </div>

                <section className="ai-reasoning-question">
                  <span>思考对象（输入上下文）</span>
                  <p>{trigger ? compact(trigger.summary || trigger.content, 320) : run.triggerMessageId ? '本次返回未包含这条输入消息，请在节点对话历史中核对' : '本次运行未记录触发消息'}</p>
                </section>

                <section className="ai-reasoning-content">
                  <header>
                    <strong>可审计思考轨迹</strong>
                    {run.thinkingUpdatedAt && <time>更新于 {formatDate(run.thinkingUpdatedAt)}</time>}
                  </header>
                  {thinking
                    ? <MarkdownRenderer text={thinking} tone="dark" />
                    : <div className="ai-reasoning-empty">
                        {running
                          ? '等待此 AI 写入首个思考检查点。'
                          : '本轮未记录思考检查点，通常表示这是启用内部审计前产生的历史运行。'}
                      </div>}
                </section>

                {run.errorMessage && <pre className="ai-run-error">{run.errorMessage}</pre>}

                <footer className="ai-reasoning-run-footer">
                  {snapshot
                    ? <span>输入上下文：{snapshot.messageCount} 条消息 / 约 {snapshot.estimatedTokens} tokens</span>
                    : <span>无输入上下文快照</span>}
                </footer>
              </article>
            )
          })}
        </div>
      )}
    </section>
  )
}

function compact(value: string, maxLength: number) {
  const normalized = value.replace(/\s+/g, ' ').trim()
  return normalized.length > maxLength ? `${normalized.slice(0, maxLength)}...` : normalized
}

function runStatusLabel(status: string) {
  const labels: Record<string, string> = {
    PENDING: '等待中',
    RUNNING: '思考中',
    SUCCESS: '已完成',
    COMPLETED: '已完成',
    FAILED: '失败',
    ERROR: '异常',
  }
  return labels[status] || status
}

function formatDate(value?: string) {
  if (!value) return ''
  return new Date(value).toLocaleString('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  })
}
