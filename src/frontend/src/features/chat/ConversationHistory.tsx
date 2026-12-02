import React, { useEffect, useMemo, useState } from 'react'
import type { AINode, Message, MessageType } from '../../shared/types'
import MarkdownRenderer from '../../shared/ui/MarkdownRenderer'
import { nodeIdentity } from '../../shared/ui/nodeIdentity'
import { useMessageHistory } from './useMessageHistory'
import { useMessageScroll } from './useMessageScroll'
import { MessagePageControls } from './MessagePageControls'

interface Props {
  nodes: AINode[]
}

interface Conversation {
  key: string
  nodeIds: [string, string]
  messages: Message[]
  latestAt: string
}

const TYPE_LABEL: Record<MessageType, string> = {
  CHAT: '消息',
  HELP_REQUEST: '求助',
  APPROVAL_REQUEST: '审批请求',
  APPROVAL_RESULT: '审批结果',
  SYSTEM_ERROR: '系统错误',
}

export default function ConversationHistory({ nodes }: Props) {
  const [selectedKey, setSelectedKey] = useState('all')
  const [query, setQuery] = useState('')
  const [nodeFilter, setNodeFilter] = useState('')
  const [debouncedQuery, setDebouncedQuery] = useState('')
  useEffect(() => { const timer = setTimeout(() => setDebouncedQuery(query), 300); return () => clearTimeout(timer) }, [query])
  const history = useMessageHistory(debouncedQuery, nodeFilter)
  const { messages, error: loadError } = history

  const nodeMap = useMemo(() => new Map(nodes.map(node => [node.id, node])), [nodes])
  const nodeName = (id: string) => nodeMap.get(id)?.name || `已删除节点 ${id.slice(0, 6)}`

  const filteredMessages = messages

  const conversations = useMemo(() => {
    const grouped = new Map<string, Message[]>()
    filteredMessages.forEach(message => {
      const ids = [message.fromNodeId, message.toNodeId].sort()
      const key = `${ids[0]}::${ids[1]}`
      grouped.set(key, [...(grouped.get(key) || []), message])
    })
    return Array.from(grouped.entries())
      .map(([key, conversationMessages]): Conversation => ({
        key,
        nodeIds: key.split('::') as [string, string],
        messages: conversationMessages,
        latestAt: conversationMessages[conversationMessages.length - 1]?.createdAt || '',
      }))
      .sort((a, b) => new Date(b.latestAt).getTime() - new Date(a.latestAt).getTime())
  }, [filteredMessages])

  useEffect(() => {
    if (selectedKey !== 'all' && !conversations.some(conversation => conversation.key === selectedKey)) {
      setSelectedKey('all')
    }
  }, [conversations, selectedKey])

  const visibleMessages = useMemo(() => {
    const selected = conversations.find(conversation => conversation.key === selectedKey)
    return [...(selected?.messages || filteredMessages)]
      .sort((a, b) => new Date(a.createdAt).getTime() - new Date(b.createdAt).getTime())
  }, [conversations, filteredMessages, selectedKey])

  const timeline = useMessageScroll(visibleMessages, JSON.stringify([selectedKey, debouncedQuery, nodeFilter, history.viewRevision]))

  const selectedConversation = conversations.find(conversation => conversation.key === selectedKey)
  const selectedTitle = selectedConversation
    ? selectedConversation.nodeIds.map(nodeName).join(' 与 ')
    : '全部对话'

  return (
    <div className="conversation-workspace">
      <header className="conversation-header">
        <div>
          <span>CONVERSATION ARCHIVE</span>
          <h1>对话历史</h1>
          <p>查看组织消息，搜索全部历史，按需加载更早记录。</p>
        </div>
        <div className="conversation-stats">
          <span><b>{messages.length}</b> 条已加载消息</span>
          <span><b>{conversations.length}</b> 组已加载会话</span>
        </div>
      </header>

      <div className="conversation-toolbar">
        <label>
          <span>搜索</span>
          <input maxLength={200} value={query} onChange={event => setQuery(event.target.value)} placeholder="搜索节点、摘要或消息内容" />
        </label>
        <label>
          <span>节点</span>
          <select value={nodeFilter} onChange={event => setNodeFilter(event.target.value)}>
            <option value="">全部节点</option>
            {nodes.map(node => <option key={node.id} value={node.id}>{node.name}</option>)}
          </select>
        </label>
      </div>

      <div className="conversation-browser">
        <aside className="conversation-list" aria-label="会话列表">
          <button type="button" aria-selected={selectedKey === 'all'} onClick={() => setSelectedKey('all')}>
            <span className="conversation-list-index">ALL</span>
            <span><strong>全部对话</strong><small>按时间查看当前加载的消息</small></span>
            <b>{filteredMessages.length}</b>
          </button>
          {conversations.map((conversation, index) => (
            <button key={conversation.key} type="button" aria-selected={selectedKey === conversation.key} onClick={() => setSelectedKey(conversation.key)}>
              <span className="conversation-list-index">{String(index + 1).padStart(2, '0')}</span>
              <span>
                <strong>{conversation.nodeIds.map(nodeName).join(' / ')}</strong>
                <small>{formatDate(conversation.latestAt)}</small>
              </span>
              <b>{conversation.messages.length}</b>
            </button>
          ))}
        </aside>

        <section className="conversation-timeline">
          <div className="conversation-timeline-header">
            <div><span>当前视图</span><strong>{selectedTitle}</strong></div>
            <small>{visibleMessages.length} 条</small>
          </div>
          <div ref={timeline.ref} onScroll={timeline.onScroll} className="conversation-messages">
            <MessagePageControls history={history} />
            {loadError && <div className="conversation-empty is-error">{loadError}</div>}
            {!history.loading && !loadError && visibleMessages.length === 0 && <div className="conversation-empty">没有符合当前条件的历史消息</div>}
            {visibleMessages.map(message => (
              <article key={message.id} className={`conversation-message type-${message.type.toLocaleLowerCase()}`}>
                <div className="conversation-message-route">
                  <span className="conversation-avatar" data-type={nodeMap.get(message.fromNodeId)?.type || 'AI'}>
                    {nodeIdentity(nodeMap.get(message.fromNodeId)).mark}
                  </span>
                  <strong>{nodeName(message.fromNodeId)}</strong>
                  <span>→</span>
                  <strong>{nodeName(message.toNodeId)}</strong>
                  <em>{TYPE_LABEL[message.type]}</em>
                  <time>{formatDate(message.createdAt)}</time>
                </div>
                <div className="conversation-message-content"><MarkdownRenderer text={message.content} tone="dark" /></div>
                {(message.taskId || !!message.round) && (
                  <footer>
                    {message.taskId && <span>任务 {message.taskId.slice(0, 8)}</span>}
                    {!!message.round && <span>轮次 R{message.round}</span>}
                  </footer>
                )}
              </article>
            ))}
          </div>
        </section>
      </div>
    </div>
  )
}

function formatDate(value: string) {
  if (!value) return '时间未记录'
  return new Date(value).toLocaleString('zh-CN', {
    month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit',
  })
}
