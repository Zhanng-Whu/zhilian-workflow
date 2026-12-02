import { useOrganizationCapabilities } from '../../shared/auth/OrganizationCapabilitiesContext'
import React, { useState, useEffect } from 'react'
import type { AINode, AIEdge, Message } from '../../shared/types'
import { artifactApi, edgeApi, nodeApi } from '../../shared/api/client'
import MarkdownRenderer from '../../shared/ui/MarkdownRenderer'
import MessageAttachments from '../nodes/components/MessageAttachments'
import { attachmentKey, findArtifactForAttachment, receiptForAttachment } from '../nodes/components/attachmentUtils'
import { nodeIdentity } from '../../shared/ui/nodeIdentity'

interface Props {
  edge: AIEdge
  nodes: AINode[]
  onEdgeDelete: (edgeId: string) => void
}

export default function EdgePanel({ edge, nodes, onEdgeDelete }: Props) {
  const { can } = useOrganizationCapabilities()
  const [messages, setMessages] = useState<Message[]>([])
  const [attachmentContent, setAttachmentContent] = useState<Record<string, string>>({})

  const sourceNode = nodes.find(n => n.id === edge.sourceNodeId)
  const targetNode = nodes.find(n => n.id === edge.targetNodeId)

  useEffect(() => {
    edgeApi.getMessages(edge.id).then(setMessages)
    const interval = setInterval(() => {
      edgeApi.getMessages(edge.id).then(setMessages)
    }, 2000)
    return () => clearInterval(interval)
  }, [edge.id])

  const handleDelete = async () => {
    if (!can('board.edit')) return
    try { await onEdgeDelete(edge.id) } catch (error: any) { alert(error.response?.data?.error || '删除连线失败') }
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
    const candidates = [msg.toNodeId, msg.fromNodeId].filter((id, index, arr) => id && arr.indexOf(id) === index)

    for (const ownerNodeId of candidates) {
      const artifacts = await nodeApi.getArtifacts(ownerNodeId)
      const artifact = findArtifactForAttachment(artifacts, fileName)
      if (artifact) {
        const text = await artifactApi.getContent(ownerNodeId, artifact.id, artifact.version)
        setAttachmentContent(prev => ({ ...prev, [key]: text }))
        return text
      }
    }

    const missing = '附件未在收件方或发送方工作区中找到'
    setAttachmentContent(prev => ({ ...prev, [key]: missing }))
    return missing
  }

  const previewAttachment = async (msg: Message, fileName: string) => {
    await loadAttachmentContent(msg, fileName)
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

  return (
    <div style={{ height: '100%', minHeight: 0, overflowY: 'auto', padding: 16, display: 'flex', flexDirection: 'column', gap: 16 }}>
      {/* Endpoints */}
      <section>
        <h3 style={sectionTitle}>连线端点</h3>
        <div style={endpointCard}>
          <span title={nodeIdentity(sourceNode).label}>{nodeIdentity(sourceNode).mark}</span>
          <span style={{ flex: 1 }}>{sourceNode?.name || edge.sourceNodeId}</span>
          <span style={{ color: "var(--primary)", fontSize: 12 }}>—</span>
          <span title={nodeIdentity(targetNode).label}>{nodeIdentity(targetNode).mark}</span>
          <span>{targetNode?.name || edge.targetNodeId}</span>
        </div>
        <button
          disabled={!can('board.edit')}
          onClick={handleDelete}
          style={{ background: "var(--danger)", color: "var(--text)", width: '100%', marginTop: 8 }}
        >
          删除连线
        </button>
      </section>

      {/* Message history */}
      <section style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        <h3 style={sectionTitle}>通信记录</h3>
        {messages.length === 0
          ? <p style={emptyText}>暂无通信记录</p>
          : [...messages].sort((a,b) => new Date(a.createdAt).getTime() - new Date(b.createdAt).getTime()).map(msg => {
            const isRight = msg.fromNodeId !== edge.sourceNodeId;
            const fromNode = nodes.find(n => n.id === msg.fromNodeId)
            const fromName = fromNode?.name || msg.fromNodeId
            const isHuman = fromNode?.type === 'HUMAN'
            const darkBubble = isDarkMessageBubble(msg.type, isRight)
            
            return (
              <div key={msg.id} style={{ display: 'flex', flexDirection: 'column', alignItems: isRight ? 'flex-end' : 'flex-start' }}>
                <div style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: 6,
                  marginBottom: 4,
                  flexDirection: isRight ? 'row-reverse' : 'row'
                }}>
                  <div style={{
                    width: 24, height: 24, borderRadius: 12,
                    background: isRight ? "var(--primary)" : "var(--primary)",
                    color: "var(--text)",
                    display: 'flex', alignItems: 'center', justifyContent: 'center', fontSize: 12
                  }}>
                    {isHuman ? '👤' : '🤖'}
                  </div>
                  <span style={{ fontSize: 12, fontWeight: 600, color: "var(--primary)" }}>
                    {fromName}
                  </span>
                  <span style={{ fontSize: 10, color: "var(--muted)" }}>{formatTime(msg.createdAt)}</span>
                  {msg.type !== 'CHAT' && (
                    <span style={{ fontSize: 10, color: typeColor(msg.type) }}>· {msg.type}</span>
                  )}
                </div>
                
                <div style={msgCard(msg.type, isRight)}>
                  <div style={messageBodyStyle}>
                    <MarkdownRenderer text={msg.content} tone={darkBubble ? 'dark' : 'light'} />
                  </div>
                  <MessageAttachments
                    msg={msg}
                    nodeId={msg.toNodeId}
                    content={attachmentContent}
                    onPreview={previewAttachment}
                    onCopy={copyAttachment}
                    onDownload={downloadAttachment}
                  />
                </div>
              </div>
            )
          })
        }
      </section>
    </div>
  )
}

const sectionTitle: React.CSSProperties = {
  fontSize: 12, fontWeight: 600, color: "var(--primary)",
  marginBottom: 8, textTransform: 'uppercase', letterSpacing: 0.5,
}
const emptyText: React.CSSProperties = { fontSize: 12, color: "var(--secondary)", padding: '4px 0' }
const endpointCard: React.CSSProperties = {
  display: 'flex', alignItems: 'center', gap: 6,
  padding: '8px 10px', background: "var(--surface)", borderRadius: 6, fontSize: 13,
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
