import React, { useMemo } from 'react'
import type { AINode, MessageType } from '../../shared/types'
import type { useMessageHistory } from '../chat/useMessageHistory'
import { useMessageScroll } from '../chat/useMessageScroll'
import { MessagePageControls } from '../chat/MessagePageControls'
import MarkdownRenderer from '../../shared/ui/MarkdownRenderer'
import { nodeIdentity } from '../../shared/ui/nodeIdentity'

interface Props {
  node: AINode
  nodes: AINode[]
  history: ReturnType<typeof useMessageHistory>
}

const TYPE_LABEL: Record<MessageType, string> = {
  CHAT: '消息',
  HELP_REQUEST: '求助',
  APPROVAL_REQUEST: '审批请求',
  APPROVAL_RESULT: '审批结果',
  SYSTEM_ERROR: '系统错误',
}

export default function AINodeConversationHistory({ node, nodes, history }: Props) {
  const { messages, error, loading } = history
  const scroll = useMessageScroll(messages, JSON.stringify([node.id, history.viewRevision]))
  const nodeMap = useMemo(() => new Map(nodes.map(item => [item.id, item])), [nodes])

  const nodeName = (id: string) => nodeMap.get(id)?.name || `已删除节点 ${id.slice(0, 6)}`

  return (
    <section className="ai-panel-view" aria-label={`${node.name} 的对话历史`}>
      <header className="ai-panel-view-header">
        <div>
          <span>CONVERSATION LOG</span>
          <h3>对话历史</h3>
          <p>此 AI 节点收发的业务消息，可加载更早记录</p>
        </div>
        <strong>已加载 {messages.length}</strong>
      </header>

      <MessagePageControls history={history} />
      <div ref={scroll.ref} onScroll={scroll.onScroll} className="ai-message-list">
        {error && <div className="ai-panel-empty is-error">{error}</div>}
        {!error && loading && messages.length === 0 && <div className="ai-panel-empty">正在加载对话历史...</div>}
        {!error && !loading && messages.length === 0 && <div className="ai-panel-empty">暂无消息</div>}
        {messages.map(message => {
          const isOwn = message.fromNodeId === node.id
          const fromNode = nodeMap.get(message.fromNodeId)
          const fromIdentity = nodeIdentity(fromNode)
          return (
            <article key={message.id} className={`ai-node-message${isOwn ? ' is-own' : ''}`}>
              <div className="ai-node-message-route">
                <span className="ai-node-message-avatar" data-type={fromNode?.type || 'AI'} title={fromIdentity.label}>
                  {fromIdentity.mark}
                </span>
                <strong>{isOwn ? '我' : nodeName(message.fromNodeId)}</strong>
                <span>→</span>
                <strong>{message.toNodeId === node.id ? '我' : nodeName(message.toNodeId)}</strong>
                <em>{TYPE_LABEL[message.type]}</em>
                <time>{formatDate(message.createdAt)}</time>
              </div>
              <div className="ai-node-message-body">
                <MarkdownRenderer text={message.content} tone="dark" />
              </div>
              {(message.taskId || !!message.round || message.attachments) && (
                <footer>
                  {message.taskId && <span>任务 {message.taskId.slice(0, 8)}</span>}
                  {!!message.round && <span>轮次 R{message.round}</span>}
                  {message.attachments && <span>包含附件</span>}
                </footer>
              )}
            </article>
          )
        })}
      </div>
    </section>
  )
}

function formatDate(value: string) {
  if (!value) return ''
  return new Date(value).toLocaleString('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  })
}
