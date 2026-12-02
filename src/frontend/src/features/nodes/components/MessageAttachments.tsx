import React, { useState } from 'react'
import type { Message } from '../../../shared/types'
import { artifactApi, nodeApi } from '../../../shared/api/client'
import type { DocxPreview } from '../../../shared/api/client'
import MarkdownRenderer from '../../../shared/ui/MarkdownRenderer'
import { attachmentKey, findArtifactForAttachment, receiptForAttachment, isDocxFile, isMarkdownFile, parseAttachments } from './attachmentUtils'
import DocumentPreviewModal from './DocumentPreviewModal'

interface Props {
  msg: Message
  nodeId: string
  content: Record<string, string>
  onPreview: (msg: Message, fileName: string) => Promise<void>
  onCopy: (msg: Message, fileName: string) => Promise<void>
  onDownload: (msg: Message, fileName: string) => Promise<void>
}

export default function MessageAttachments({
  msg, content, nodeId, onPreview, onCopy, onDownload,
}: Props) {
  const attachments = parseAttachments(msg)
  const [documentPreview, setDocumentPreview] = useState<DocxPreview | null>(null)
  const [previewingFile, setPreviewingFile] = useState<string | null>(null)
  const [previewError, setPreviewError] = useState<string | null>(null)
  if (attachments.length === 0) return null

  const resolveArtifact = async (fileName: string) => {
    const receipt = receiptForAttachment(msg, fileName)
    if(receipt)return { ownerNodeId: receipt.nodeId, artifact: { id: receipt.artifactId, version: receipt.version, fileName: receipt.fileName } }
    const candidates = [nodeId, msg.fromNodeId, msg.toNodeId]
      .filter((id, i, arr): id is string => Boolean(id) && arr.indexOf(id) === i)
    for (const ownerNodeId of candidates) {
      try {
        const artifacts = await nodeApi.getArtifacts(ownerNodeId)
        const artifact = findArtifactForAttachment(artifacts, fileName)
        if (artifact) return { ownerNodeId, artifact }
      } catch {}
    }
    return null
  }

  const handleDownloadDocx = async (fileName: string) => {
    const resolved = await resolveArtifact(fileName)
    if (resolved) {
      const blob = await artifactApi.downloadDocx(resolved.ownerNodeId, resolved.artifact.id, resolved.artifact.version)
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      const baseName = resolved.artifact.fileName.replace(/\.[^.]+$/, '').split('/').pop() || fileName.replace(/\.[^.]+$/, '')
      a.download = baseName + '.docx'
      a.click()
      URL.revokeObjectURL(url)
      return
    }
    alert('未找到文件，无法转换')
  }

  const handleDownloadBinary = async (fileName: string) => {
    const resolved = await resolveArtifact(fileName)
    if (resolved) {
      const blob = await artifactApi.downloadBinary(resolved.ownerNodeId, resolved.artifact.id, resolved.artifact.version)
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = resolved.artifact.fileName.split('/').pop() || fileName.split('/').pop() || fileName
      a.click()
      URL.revokeObjectURL(url)
      return
    }
    alert('未找到文件')
  }

  const handlePreviewDocx = async (fileName: string) => {
    setPreviewingFile(fileName)
    setPreviewError(null)
    try {
      const resolved = await resolveArtifact(fileName)
      if (!resolved) throw new Error('未找到文件')
      setDocumentPreview(await artifactApi.previewDocx(resolved.ownerNodeId, resolved.artifact.id, resolved.artifact.version))
    } catch (error: any) {
      setPreviewError(error.response?.data?.error || error.message || 'Word 预览失败')
    } finally {
      setPreviewingFile(null)
    }
  }

  return (
    <div style={{ marginTop: 8, display: 'flex', flexDirection: 'column', gap: 6 }}>
      {attachments.map(fileName => {
        const key = attachmentKey(msg, fileName)
        const isMd = isMarkdownFile(fileName)
        const isDocx = isDocxFile(fileName)
        return (
          <div key={fileName} style={{ background: "var(--surface)", border: "1px solid var(--border)", borderRadius: 4, padding: 8 }}>
            <div style={{ display: 'flex', gap: 6, alignItems: 'center', flexWrap: 'wrap' }}>
              <span style={{ flex: 1, fontSize: 12, color: "var(--primary)", overflow: 'hidden', textOverflow: 'ellipsis' }}>
                {isDocx ? '📄' : '📎'} {fileName}
              </span>
              {isDocx
                ? <button onClick={() => handlePreviewDocx(fileName)} disabled={previewingFile === fileName} style={attachmentButton}>
                    {previewingFile === fileName ? '加载中' : '预览'}
                  </button>
                : <button onClick={() => onPreview(msg, fileName)} style={attachmentButton}>预览</button>
              }
              {!isDocx && <button onClick={() => onCopy(msg, fileName)} style={attachmentButton}>复制</button>}
              {isDocx
                ? <button onClick={() => handleDownloadBinary(fileName)} style={attachmentButtonPrimary}>下载文件</button>
                : <button onClick={() => onDownload(msg, fileName)} style={attachmentButton}>下载</button>
              }
              {isMd && (
                <button onClick={() => handleDownloadDocx(fileName)} style={attachmentButtonPrimary}>
                  📝 下载Word
                </button>
              )}
            </div>
            {content[key] && (
              isMarkdownFile(fileName)
                ? (
                  <div style={attachmentPreviewStyle}>
                    <MarkdownRenderer text={content[key]} />
                  </div>
                )
                : !isDocx && (
                  <pre style={attachmentPreStyle}>
                    {content[key]}
                  </pre>
                )
            )}
            {isDocx && previewError && <div style={{ marginTop: 6, color: "var(--danger)", fontSize: 11 }}>{previewError}</div>}
          </div>
        )
      })}
      {documentPreview && <DocumentPreviewModal preview={documentPreview} onClose={() => setDocumentPreview(null)} />}
    </div>
  )
}

const attachmentButton: React.CSSProperties = {
  background: "var(--page)",
  color: "var(--primary)",
  fontSize: 11,
  padding: '2px 6px',
  border: "1px solid var(--border)",
  borderRadius: 4,
  cursor: 'pointer',
}

const attachmentButtonPrimary: React.CSSProperties = {
  background: "var(--primary)",
  color: "var(--on-accent)",
  fontSize: 11,
  padding: '2px 8px',
  borderRadius: 4,
  border: 'none',
  cursor: 'pointer',
  fontWeight: 600,
}

const attachmentPreviewStyle: React.CSSProperties = {
  marginTop: 6,
  maxHeight: 260,
  overflow: 'auto',
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 4,
  padding: 8,
}

const attachmentPreStyle: React.CSSProperties = {
  marginTop: 6,
  maxHeight: 260,
  overflow: 'auto',
  whiteSpace: 'pre-wrap',
  wordBreak: 'break-word',
  fontSize: 11,
  lineHeight: 1.5,
  color: "var(--text)",
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 4,
  padding: 8,
}
