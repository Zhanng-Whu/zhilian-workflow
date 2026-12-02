import TaskOptionsFields from '../tasks/TaskOptionsFields'
import type { TaskOptions } from '../tasks/taskContract'
import '../tasks/tasks.css'
import { getRequestScope } from '../../shared/api/scope'
import { useOrganizationCapabilities } from '../../shared/auth/OrganizationCapabilitiesContext'
import { boardRevision } from '../canvas/boardApi'
import React, { useState, useEffect, useRef } from 'react'
import type { AINode, AIEdge, Message, Account, HumanRequest } from '../../shared/types'
import { nodeApi, messageApi, artifactApi, accountApi, humanRequestApi } from '../../shared/api/client'
import MarkdownRenderer from '../../shared/ui/MarkdownRenderer'
import MessageAttachments from './components/MessageAttachments'
import RejectDialog from './components/RejectDialog'
import { attachmentKey, findArtifactForAttachment, receiptForAttachment } from './components/attachmentUtils'
import HumanRequestInbox from './components/HumanRequestInbox'
import { nodeIdentity } from '../../shared/ui/nodeIdentity'
import { useMessageHistory } from '../chat/useMessageHistory'
import { useMessageScroll } from '../chat/useMessageScroll'
import { MessagePageControls } from '../chat/MessagePageControls'
import { createLiveSnapshot } from '../../shared/lib/liveSnapshot'
import { useApprovalInbox } from '../chat/useApprovalInbox'

interface Props {
  initialView?: 'overview' | 'requests' | 'approvals'
  node: AINode
  nodes: AINode[]
  edges: AIEdge[]
  onNodeUpdate: (node: AINode) => void
  onNodeDelete: (nodeId: string) => void
}

export default function HumanNodePanel({ node, nodes, edges, onNodeUpdate, onNodeDelete, initialView = 'overview' }: Props) {
  const { can } = useOrganizationCapabilities()
  const canEdit = can('board.edit')
  const editRevision = useRef<number>()
  const deleteRevision = useRef<number>()
  const beginEdit = () => { if (editRevision.current === undefined) editRevision.current = boardRevision() }
  const canSend = can('task.run') && node.ownerAccountId === getRequestScope().accountId
  const [activeView, setActiveView] = useState<'overview' | 'history' | 'requests' | 'approvals'>(initialView)
  const history = useMessageHistory('', node.id, activeView === 'history')
  const approvals = useApprovalInbox(node.id, activeView === 'approvals')
  const messages = activeView === 'approvals' ? approvals.messages : history.messages
  const timeline = useMessageScroll(messages, JSON.stringify([node.id, activeView, history.viewRevision]))
  const [humanRequests, setHumanRequests] = useState<HumanRequest[]>([])
  const [requestError, setRequestError] = useState('')
  const [selectedTarget, setSelectedTarget] = useState('')
  const [inputText, setInputText] = useState('')
  const [taskOptions, setTaskOptions] = useState<TaskOptions>({})
  const [selectedFiles, setSelectedFiles] = useState<File[]>([])
  const [attachmentContent, setAttachmentContent] = useState<Record<string, string>>({})
  const [sending, setSending] = useState(false)
  const sendingRef = useRef(false)
  const [msgError, setMsgError] = useState('')
  const [resolvedApprovals, setResolvedApprovals] = useState<Set<string>>(new Set())
  const [pendingApprovals, setPendingApprovals] = useState<Set<string>>(new Set())
  const approvalLocks = useRef(new Set<string>())
  const [rejectTarget, setRejectTarget] = useState<Message | null>(null)
  const [rejectReason, setRejectReason] = useState('')
  const [rejecting, setRejecting] = useState(false)
  const [accounts, setAccounts] = useState<Account[]>([])
  const [confirmDelete, setConfirmDelete] = useState(false)
  const [deleteError, setDeleteError] = useState<string | null>(null)
  const [editName, setEditName] = useState(node.name)
  const [savingName, setSavingName] = useState(false)
  const fileInputRef = useRef<HTMLInputElement>(null)

  useEffect(() => {
    setEditName(node.name)
    setActiveView(initialView)
  }, [node.id])

  const refreshHumanRequests = () => window.dispatchEvent(new CustomEvent('coworker-node-activity', { detail: { nodeIds: [node.id] } }))

  useEffect(() => {
    return createLiveSnapshot({
      read: () => humanRequestApi.list(node.id),
      apply: items => { setHumanRequests(items.filter(item => item.status === 'OPEN' || item.status === 'PARTIAL')); setRequestError('') },
      error: () => setRequestError('待办同步暂时中断，已保留上次内容'),
      signal: getRequestScope().signal, events: window, visibility: document, visible: () => !document.hidden,
    })
  }, [node.id])
  useEffect(() => { const load = () => { accountApi.getAll().then(setAccounts).catch(() => {}) }; load(); window.addEventListener('coworker-members-changed', load); return () => window.removeEventListener('coworker-members-changed', load) }, [])

  useEffect(() => { if (editRevision.current === undefined) setEditName(node.name) }, [node.name])

  const handleSaveName = async () => {
    if (!canEdit) return
    const trimmed = editName.trim()
    if (!trimmed || trimmed === node.name) return
    setSavingName(true)
    try {
      const updated = await nodeApi.update(node.id, { name: trimmed }, editRevision.current)
      editRevision.current = undefined
      onNodeUpdate(updated)
    } catch (error: any) {
      editRevision.current = undefined; setEditName(node.name)
      alert(error.response?.data?.error || '保存失败，本次修改未保存')
    } finally {
      setSavingName(false)
    }
  }

  const handleAccountChange = async (accountId: string) => {
    if (!canEdit) return
    try { const updated = await nodeApi.update(node.id, { ownerAccountId: accountId }); onNodeUpdate(updated) }
    catch (error: any) { alert(error.response?.data?.error || '设置责任人失败') }
  }

  const handleCreateAccount = () => {
    window.dispatchEvent(new CustomEvent('coworker-manage-members'))
  }

  const connectedNodes = edges
    .filter(e => e.sourceNodeId === node.id || e.targetNodeId === node.id)
    .map(e => {
      const otherId = e.sourceNodeId === node.id ? e.targetNodeId : e.sourceNodeId
      return nodes.find(n => n.id === otherId)
    })
    .filter(Boolean) as AINode[]

  const aiConnected = connectedNodes.filter(n => n.type === 'AI')

  const handleSend = async () => {
    if (sendingRef.current) return
    if (!canSend) { alert('请使用绑定本人账号的真人节点发送消息'); return }
    if ((!inputText.trim() && selectedFiles.length === 0) || !selectedTarget) return
    sendingRef.current = true; setSending(true)
    try {
      const attachFiles: string[] = []
      const inputs: Array<{ artifactId: string; version: number }> = []
      for (const selectedFile of selectedFiles) {
        const artifact = await artifactApi.upload(selectedTarget, selectedFile, node.id)
        attachFiles.push(artifact.fileName)
        if(taskOptions.onlyPinnedInputs)inputs.push({ artifactId: artifact.id, version: artifact.version })
      }
      await nodeApi.sendMessage(selectedTarget, inputText.trim(), attachFiles, undefined, node.id, { ...taskOptions, inputs })
      setInputText('')
      setSelectedFiles([])
      refreshHumanRequests()
    } catch (e: any) {
      alert(e.response?.data?.error || '发送失败')
    } finally {
      sendingRef.current = false; setSending(false)
    }
  }

  const handleApprove = async (msgId: string) => {
    if (!canSend || approvalLocks.current.has(msgId) || resolvedApprovals.has(msgId)) return
    approvalLocks.current.add(msgId); setPendingApprovals(new Set(approvalLocks.current))
    try { await messageApi.approve(msgId); setResolvedApprovals(previous => new Set([...previous, msgId])); setMsgError(''); refreshHumanRequests() }
    catch (e: any) { setMsgError(e.response?.data?.error || '审批失败，请刷新后重试') }
    finally { approvalLocks.current.delete(msgId); setPendingApprovals(new Set(approvalLocks.current)) }
  }

  const openRejectDialog = (msg: Message) => {
    if (!canSend) return
    setMsgError('')
    setRejectTarget(msg)
    setRejectReason('')
  }

  const submitReject = async () => {
    if (!canSend || !rejectTarget || approvalLocks.current.has(rejectTarget.id) || resolvedApprovals.has(rejectTarget.id)) return
    const id = rejectTarget.id
    approvalLocks.current.add(id); setPendingApprovals(new Set(approvalLocks.current))
    setRejecting(true)
    try {
      await messageApi.reject(id, rejectReason.trim() || undefined)
      setResolvedApprovals(previous => new Set([...previous, id])); setMsgError('')
      setRejectTarget(null)
      setRejectReason('')
      refreshHumanRequests()
    } catch (e: any) {
      setMsgError(e.response?.data?.error || '驳回失败，请重试')
    } finally {
      approvalLocks.current.delete(id); setPendingApprovals(new Set(approvalLocks.current))
      setRejecting(false)
    }
  }

  const handleDelete = async () => {
    if (!canEdit) return
    if (!confirmDelete) {
      deleteRevision.current = boardRevision()
      setConfirmDelete(true)
      setDeleteError(null)
      setTimeout(() => setConfirmDelete(false), 3000)
      return
    }
    try {
      await nodeApi.delete(node.id, deleteRevision.current)
      onNodeDelete(node.id)
    } catch (e: any) {
      setDeleteError(e.response?.data?.error || '删除失败')
      setConfirmDelete(false)
    }
  }

  const loadAttachmentContent = async (msg: Message, fileName: string) => {
    const key = attachmentKey(msg, fileName)
    const receipt = receiptForAttachment(msg, fileName)
    if (receipt) {
      const text = await artifactApi.getContent(receipt.nodeId, receipt.artifactId, receipt.version)
      setAttachmentContent(prev => ({ ...prev, [key]: text }))
      return text
    }
    if (attachmentContent[key]) return attachmentContent[key]
    const candidates = [node.id, msg.fromNodeId].filter((id, index, arr) => id && arr.indexOf(id) === index)

    for (const ownerNodeId of candidates) {
      const artifacts = await nodeApi.getArtifacts(ownerNodeId)
      const artifact = findArtifactForAttachment(artifacts, fileName)
      if (artifact) {
        const text = await artifactApi.getContent(ownerNodeId, artifact.id, artifact.version)
        setAttachmentContent(prev => ({ ...prev, [key]: text }))
        return text
      }
    }

    const missing = '附件未在真人工作区或发送方工作区中找到'
    setAttachmentContent(prev => ({ ...prev, [key]: missing }))
    return missing
  }

  const copyAttachment = async (msg: Message, fileName: string) => {
    const text = await loadAttachmentContent(msg, fileName)
    await navigator.clipboard.writeText(text)
  }

  const downloadAttachment = async (msg: Message, fileName: string) => {
    const text = await loadAttachmentContent(msg, fileName)
    const blob = new Blob([text], { type: 'text/plain;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = fileName.split('/').pop() || fileName
    a.click()
    URL.revokeObjectURL(url)
  }

  const previewAttachment = async (msg: Message, fileName: string) => {
    try {
      await loadAttachmentContent(msg, fileName)
    } catch (e: any) {
      const key = attachmentKey(msg, fileName)
      const missing = e.response?.data?.error || e.message || '附件读取失败'
      setAttachmentContent(prev => ({ ...prev, [key]: missing }))
    }
  }

  return (
    <div style={humanPanelStyle}>
      <nav className="human-panel-nav" aria-label="真人节点功能">
        <button
          type="button"
          className="human-panel-tab"
          aria-selected={activeView === 'overview'}
          onClick={() => setActiveView('overview')}
        >
          <span className="human-panel-tab-icon" aria-hidden="true">01</span>
          <span>节点操作</span>
        </button>
        <button
          type="button"
          className="human-panel-tab"
          aria-selected={activeView === 'history'}
          onClick={() => setActiveView('history')}
        >
          <span className="human-panel-tab-icon" aria-hidden="true">02</span>
          <span>对话历史</span>
          {history.messages.length > 0 && <small>{history.messages.length}</small>}
        </button>
        <button type="button" className="human-panel-tab" aria-selected={activeView === 'approvals'} onClick={() => setActiveView('approvals')}>
          <span className="human-panel-tab-icon" aria-hidden="true">待审</span><span>待审批</span>
        </button>
        <button
          type="button"
          className="human-panel-tab"
          aria-selected={activeView === 'requests'}
          onClick={() => setActiveView('requests')}
        >
          <span className="human-panel-tab-icon" aria-hidden="true">03</span>
          <span>待处理请求</span>
          {humanRequests.length > 0 && <small>{humanRequests.length}</small>}
        </button>
      </nav>

      {activeView === 'overview' && <div style={actionPaneStyle}>
        {/* 节点名称 */}
        <section style={formSectionStyle}>
          <h3 style={sectionTitle}>节点名称</h3>
          <div style={{ display: 'flex', gap: 8 }}>
            <input
              value={editName}
              readOnly={!canEdit}
              onChange={e => { beginEdit(); setEditName(e.target.value) }}
              onKeyDown={e => e.key === 'Enter' && handleSaveName()}
              style={{ flex: 1 }}
            />
            <button
              onClick={handleSaveName}
              disabled={!canEdit || savingName || !editName.trim() || editName.trim() === node.name}
              style={{ background: "var(--primary)", color: "var(--on-accent)", border: 'none', borderRadius: 6, padding: '0 12px', fontSize: 12, cursor: 'pointer' }}
            >
              {savingName ? '...' : '保存'}
            </button>
          </div>
        </section>

        {/* 绑定账号 */}
        <section style={formSectionStyle}>
        <h3 style={sectionTitle}>
          绑定账号
          <span style={{ fontWeight: 400, color: "var(--muted)", fontSize: 11, marginLeft: 6 }}>（可选）</span>
        </h3>
        <p style={{ fontSize: 11, color: "var(--muted)", margin: '0 0 8px' }}>
          只有所绑定的账号本人可以使用此节点发送消息和响应人工请求。
        </p>
        <select
          disabled={!canEdit}
          value={node.ownerAccountId || ''}
          onChange={e => {
            if (e.target.value === '__new__') handleCreateAccount()
            else handleAccountChange(e.target.value)
          }}
          style={{ width: '100%' }}
        >
          <option value="">— 未绑定 —</option>
          {accounts.map(a => (
            <option key={a.id} value={a.id}>{a.name}</option>
          ))}
          <option value="__new__">＋ 管理空间成员…</option>
        </select>
        </section>

        {/* Connected nodes */}
        <section style={formSectionStyle}>
        <h3 style={sectionTitle}>已连线节点</h3>
        {connectedNodes.length === 0
          ? <p style={emptyText}>暂无连线</p>
          : connectedNodes.map(n => (
            <div key={n.id} style={tagStyle}>
              <span title={nodeIdentity(n).label}>{nodeIdentity(n).mark}</span>
              <span>{n.name}</span>
              <span style={{ color: "var(--secondary)", fontSize: 11 }}>{n.type}</span>
            </div>
          ))
        }
        </section>

        {/* Send message */}
        <section style={formSectionStyle}>
        <h3 style={sectionTitle}>发送消息给 AI 节点</h3>
        {!canSend && <p role="status" style={{ fontSize: 12, color: "var(--warning)" }}>{can('task.run') ? '当前节点未绑定你的账号，请使用本人节点，或由组织管理员调整责任人。' : '你当前没有执行任务的权限，请联系组织管理员。'}</p>}
        <select
          value={selectedTarget}
          disabled={!canSend || sending}
          onChange={e => setSelectedTarget(e.target.value)}
          style={{ marginBottom: 8 }}
        >
          <option value="">— 选择目标节点 —</option>
          {aiConnected.map(n => (
            <option key={n.id} value={n.id}>{n.name}</option>
          ))}
        </select>
        <textarea
          disabled={!canSend || sending}
          value={inputText}
          onChange={e => setInputText(e.target.value)}
          placeholder="输入消息..."
          rows={5}
          style={messageTextareaStyle}
          onKeyDown={e => { if (e.ctrlKey && e.key === 'Enter') handleSend() }}
        />
        <details><summary>交付形式、操作限制与资料版本</summary><TaskOptionsFields value={taskOptions} onChange={setTaskOptions} disabled={!canSend || sending} /></details>
        <div style={{ display: 'flex', gap: 8, marginTop: 8 }}>
          <button
            onClick={() => fileInputRef.current?.click()}
            disabled={!canSend || sending}
            style={{ background: "var(--page)", color: "var(--primary)" }}
            type="button"
          >
            附加文件
          </button>
          <button
            onClick={handleSend}
            disabled={!canSend || sending || (!inputText.trim() && selectedFiles.length === 0) || !selectedTarget}
            style={{ background: "var(--primary)", color: "var(--text)", flex: 1 }}
          >
            {sending ? '发送中...' : '发送 (Ctrl+Enter)'}
          </button>
        </div>
        <input
          ref={fileInputRef}
          type="file"
          multiple
          style={{ display: 'none' }}
          onChange={e => {
            const files = Array.from(e.target.files || [])
            setSelectedFiles(prev => [...prev, ...files])
            e.currentTarget.value = ''
          }}
        />
        {selectedFiles.length > 0 && (
          <div style={{ marginTop: 8, display: 'flex', flexDirection: 'column', gap: 6 }}>
            {selectedFiles.map((file, index) => (
              <div key={`${file.name}-${file.size}-${index}`} style={{ fontSize: 12, color: "var(--primary)", display: 'flex', gap: 8, alignItems: 'center' }}>
                <span style={{ flex: 1, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                  附件: {file.name}
                </span>
                <button
                  onClick={() => setSelectedFiles(prev => prev.filter((_, i) => i !== index))}
                  disabled={sending}
                  style={{ background: "var(--page)", color: "var(--primary)", fontSize: 11, padding: '2px 6px' }}
                  type="button"
                >
                  移除
                </button>
              </div>
            ))}
          </div>
        )}
        </section>

        <section style={dangerSectionStyle}>
        <h3 style={{ ...sectionTitle, color: "var(--danger)" }}>危险操作</h3>
        <button
          disabled={!canEdit}
          onClick={handleDelete}
          style={confirmDelete ? dangerButtonConfirmStyle : dangerButtonStyle}
        >
          {confirmDelete ? '再次点击确认删除' : '删除真人节点'}
        </button>
        {deleteError && (
          <p style={{ fontSize: 11, color: "var(--danger)", margin: '6px 0 0', lineHeight: 1.4 }}>
            {deleteError}
          </p>
        )}
        </section>
      </div>}

      {/* Chat History */}
      {(activeView === 'history' || activeView === 'approvals') && <div style={historyPaneStyle} ref={activeView === 'history' ? timeline.ref : undefined} onScroll={activeView === 'history' ? timeline.onScroll : undefined}>
        <div style={historyHeaderStyle}>
          <div>
            <h3 style={sectionTitle}>{activeView === 'approvals' ? '待审批' : '对话历史'}</h3>
            <p style={{ ...emptyText, padding: 0 }}>{activeView === 'approvals' ? '仅显示分配给本人的未处理审批，较早请求优先；失效审批保留在历史中。' : '查看此节点收发的消息，可加载更早记录'}</p>
          </div>
          <span style={historyCountStyle}>{messages.length} 已加载</span>
        </div>
        {msgError && <p style={{ color: "var(--danger)", fontSize: 12, padding: '4px 0' }}>⚠ {msgError}</p>}
        {(activeView === 'approvals' ? approvals.error : history.error) && <p role="status" style={emptyText}>{activeView === 'approvals' ? approvals.error : history.error}</p>}
        {activeView === 'history' ? <MessagePageControls history={history} /> : <div className="message-page-controls">
          <button onClick={refreshHumanRequests} disabled={approvals.loading}>刷新待审批</button>
          <button onClick={approvals.previous} disabled={approvals.page === 1 || approvals.loading}>上一页</button>
          <span>第 {approvals.page} 页</span>
          <button onClick={approvals.next} disabled={!approvals.hasNext || approvals.loading}>下一页</button>
          {approvals.page > 1 && <button onClick={approvals.first}>回到第一页</button>}
          {approvals.loading && <span role="status">正在加载待审批…</span>}
        </div>}
        {!(activeView === 'approvals' ? approvals.loading || approvals.error : history.loading || history.error) && messages.length === 0
          ? <p style={emptyText}>{activeView === 'approvals' ? (approvals.page > 1 ? '本页没有待审批，可回到第一页查看其他请求' : '此节点暂无分配给你的待审批') : '暂无消息'}</p>
          : messages.map(msg => {
            const isMe = msg.fromNodeId === node.id;
            const fromNode = nodes.find(n => n.id === msg.fromNodeId)
            const toNode = nodes.find(n => n.id === msg.toNodeId)
            const fromName = isMe ? '我' : (fromNode?.name || msg.fromNodeId)
            const toName = isMe ? (toNode?.name || msg.toNodeId) : node.name
            const isHuman = fromNode?.type === 'HUMAN'
            const darkBubble = isDarkMessageBubble(msg.type, isMe)
            return (
              <div key={msg.id} style={{ display: 'flex', flexDirection: 'column', alignItems: isMe ? 'flex-end' : 'flex-start' }}>
                <div style={{
                  display: 'flex', alignItems: 'center', gap: 6, marginBottom: 4,
                  flexDirection: isMe ? 'row-reverse' : 'row'
                }}>
                  <div style={{
                    width: 24, height: 24, borderRadius: 12,
                    background: isMe ? "var(--primary)" : "var(--primary)",
                    color: "var(--text)",
                    display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: 12
                  }}>
                    {(isMe || isHuman) ? '👤' : '🤖'}
                  </div>
                  <span style={{ fontSize: 12, fontWeight: 600, color: "var(--primary)" }}>{fromName}</span>
                  <span style={{ fontSize: 10, color: "var(--muted)" }}>→ {toName}</span>
                  <span style={{ fontSize: 10, color: "var(--muted)" }}>{formatTime(msg.createdAt)}</span>
                  {msg.type !== 'CHAT' && (
                    <span style={{ fontSize: 10, color: typeColor(msg.type) }}>· {msg.type}</span>
                  )}
                </div>
                <div style={msgCard(msg.type, isMe)}>
                  <div style={messageBodyStyle}>
                    <MarkdownRenderer text={msg.content} tone={darkBubble ? 'dark' : 'light'} />
                  </div>
                  <MessageAttachments
                    msg={msg}
                    nodeId={node.id}
                    content={attachmentContent}
                    onPreview={previewAttachment}
                    onCopy={copyAttachment}
                    onDownload={downloadAttachment}
                  />
                  {canSend && msg.toNodeId === node.id && msg.type === 'APPROVAL_REQUEST' && !msg.processed && !resolvedApprovals.has(msg.id) && !isMe && (
                    <div style={{ display: 'flex', gap: 8, marginTop: 8 }}>
                      <button
                        onClick={() => handleApprove(msg.id)}
                        disabled={pendingApprovals.has(msg.id)}
                        style={{ background: "var(--page)", color: "var(--success)", border: "1px solid var(--success-border)", flex: 1, padding: '4px 8px', borderRadius: 4, fontSize: 12 }}
                      >✓ 批准</button>
                      <button
                        onClick={() => openRejectDialog(msg)}
                        disabled={pendingApprovals.has(msg.id)}
                        style={{ background: "var(--page)", color: "var(--danger)", border: "1px solid var(--border)", flex: 1, padding: '4px 8px', borderRadius: 4, fontSize: 12 }}
                      >✗ 驳回</button>
                    </div>
                  )}
                  {msg.type === 'APPROVAL_REQUEST' && (msg.processed || resolvedApprovals.has(msg.id)) && (
                    <div style={{ marginTop: 6, fontSize: 11, color: "var(--muted)" }}>已处理</div>
                  )}
                </div>
              </div>
            )
          })
        }
      </div>}

      {activeView === 'requests' && (
        <div style={{ flex: 1, minWidth: 0, overflowY: 'auto' }}>
        {requestError && <p role="status" style={emptyText}>{requestError}</p>}
        <HumanRequestInbox
          humanNodeId={node.id}
          requests={humanRequests}
          onResponded={refreshHumanRequests}
        />
        </div>
      )}

      {rejectTarget && (
        <RejectDialog
          message={rejectTarget}
          fromName={nodes.find(n => n.id === rejectTarget.fromNodeId)?.name || rejectTarget.fromNodeId}
          reason={rejectReason}
          rejecting={rejecting}
          error={msgError}
          onReasonChange={setRejectReason}
          onCancel={() => { setRejectTarget(null); setRejectReason('') }}
          onSubmit={submitReject}
        />
      )}
    </div>
  )
}

const sectionTitle: React.CSSProperties = {
  fontSize: 12, fontWeight: 600, color: "var(--primary)",
  marginBottom: 8, textTransform: 'uppercase', letterSpacing: 0.5,
}
const humanPanelStyle: React.CSSProperties = {
  height: '100%',
  minHeight: 0,
  display: 'flex',
  flexDirection: 'row',
  background: "var(--surface)",
}
const actionPaneStyle: React.CSSProperties = {
  flex: 1,
  minWidth: 0,
  minHeight: 0,
  display: 'flex',
  flexDirection: 'column',
  gap: 18,
  padding: 18,
  background: "var(--surface)",
  overflowY: 'auto',
}
const historyPaneStyle: React.CSSProperties = {
  flex: 1,
  minWidth: 0,
  minHeight: 0,
  overflowY: 'auto',
  display: 'flex',
  flexDirection: 'column',
  gap: 16,
  padding: 18,
  background: "var(--surface)",
}
const historyHeaderStyle: React.CSSProperties = {
  display: 'flex',
  alignItems: 'flex-start',
  justifyContent: 'space-between',
  gap: 12,
  paddingBottom: 12,
  borderBottom: "1px solid var(--border)",
}
const historyCountStyle: React.CSSProperties = {
  minWidth: 28,
  height: 28,
  display: 'grid',
  placeItems: 'center',
  border: "1px solid var(--primary-border)",
  borderRadius: 6,
  color: "var(--muted)",
  fontSize: 11,
  fontWeight: 700,
}
const emptyText: React.CSSProperties = { fontSize: 12, color: "var(--secondary)", padding: '4px 0' }
const formSectionStyle: React.CSSProperties = {
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 8,
  padding: 14,
  boxShadow: '0 1px 2px rgba(15,23,42,0.03)',
}
const tagStyle: React.CSSProperties = {
  display: 'flex', alignItems: 'center', gap: 6,
  padding: '8px 10px', background: "var(--surface)", borderRadius: 6,
  marginBottom: 6, fontSize: 13,
}
const dangerSectionStyle: React.CSSProperties = {
  ...formSectionStyle,
  background: "var(--surface)",
  border: "1px solid var(--border)",
}
const messageTextareaStyle: React.CSSProperties = {
  minHeight: 132,
  lineHeight: 1.55,
  padding: 12,
}
const dangerButtonStyle: React.CSSProperties = {
  background: "var(--surface)",
  color: "var(--danger)",
  border: "1px solid var(--border)",
  width: '100%',
  fontWeight: 700,
  borderRadius: 6,
}
const dangerButtonConfirmStyle: React.CSSProperties = {
  ...dangerButtonStyle,
  background: "var(--danger)",
  color: "var(--on-accent)",
  border: "1px solid var(--danger-border)",
}
const msgCard = (type: string, isRight: boolean): React.CSSProperties => {
  const isError = type === 'SYSTEM_ERROR'
  const isHelp = type === 'HELP_REQUEST'
  const isApprove = type === 'APPROVAL_REQUEST' || type === 'APPROVAL_RESULT'
  return {
    background: isError ? "var(--surface)" : isHelp ? "var(--surface)" : isApprove ? "var(--surface)" : isRight ? "var(--primary)" : "var(--surface)",
    color: isRight && !isError && !isApprove && !isHelp ? "var(--text)" : "var(--text)",
    border: isError ? "1px solid var(--danger-border)" : isHelp ? "1px solid var(--border)" : isApprove ? "1px solid var(--warning-border)" : isRight ? 'none' : "1px solid var(--border)",
    borderRadius: 16,
    borderTopRightRadius: isRight ? 4 : 16,
    borderTopLeftRadius: !isRight ? 4 : 16,
    padding: '10px 14px',
    maxWidth: '85%', width: 'fit-content',
    boxShadow: '0 2px 8px rgba(0,0,0,0.06)',
    overflowX: 'auto',
  }
}
const messageBodyStyle: React.CSSProperties = {}
const isDarkMessageBubble = (type: string, isRight: boolean) => {
  const isError = type === 'SYSTEM_ERROR'
  const isHelp = type === 'HELP_REQUEST'
  const isApprove = type === 'APPROVAL_REQUEST' || type === 'APPROVAL_RESULT'
  return isRight && !isError && !isApprove && !isHelp
}
const typeColor = (type: string) => {
  if (type === 'HELP_REQUEST') return '#7c3aed'
  if (type === 'APPROVAL_REQUEST') return '#f08040'
  if (type === 'APPROVAL_RESULT') return '#40a060'
  return '#888'
}
const formatTime = (s: string) => new Date(s).toLocaleTimeString('zh', { hour: '2-digit', minute: '2-digit', second: '2-digit' })
