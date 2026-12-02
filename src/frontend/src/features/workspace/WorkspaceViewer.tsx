import React, { useState, useEffect, useRef } from 'react'
import type { Artifact } from '../../shared/types'
import { nodeApi, artifactApi } from '../../shared/api/client'
import { getRequestScope } from '../../shared/api/scope'
import type { DocxPreview } from '../../shared/api/client'
import MarkdownRenderer from '../../shared/ui/MarkdownRenderer'
import DocumentPreviewModal from '../nodes/components/DocumentPreviewModal'

interface Props {
  nodeId: string
}

export default function WorkspaceViewer({ nodeId }: Props) {
  const [artifacts, setArtifacts] = useState<Artifact[]>([])
  const [selected, setSelected] = useState<string | null>(null)
  const [versions, setVersions] = useState<Array<{version:number;file_size:number;created_at:string}>>([])
  const [selectedSnapshot, setSelectedSnapshot] = useState<Artifact | null>(null)
  const currentNode = useRef(nodeId)
  const generation = useRef(0)
  const listSequence = useRef(0)
  const selectionSequence = useRef(0)
  const latestArtifacts = useRef<Artifact[]>([])
  currentNode.current = nodeId
  const cacheKey = (a: Artifact) => JSON.stringify([getRequestScope().accountId,getRequestScope().workspaceId,nodeId,a.id,a.version,a.updatedAt])
  const [content, setContent] = useState<Record<string, string>>({})
  const [error, setError] = useState<string | null>(null)
  const [documentPreview, setDocumentPreview] = useState<DocxPreview | null>(null)

  const refresh = () => {
    const request = ++listSequence.current
    return nodeApi.getArtifacts(nodeId)
    .then(result => {
      if(currentNode.current !== nodeId || request !== listSequence.current) return
      latestArtifacts.current = result
      setArtifacts(result)
      setError(null)
    })
    .catch((e: any) => {
      if(currentNode.current !== nodeId || request !== listSequence.current) return
      if([401,403,404].includes(e.response?.status)) { setContent({});setArtifacts([]);setSelected(null);setDocumentPreview(null) }
      setError(e.response?.data?.error || '工作区加载失败')
    })
  }

  useEffect(() => {
    setSelected(null);setSelectedSnapshot(null);setVersions([]);setContent({});setArtifacts([]);setDocumentPreview(null);setError(null)
    generation.current++;selectionSequence.current++
    refresh()
    const interval = setInterval(() => { if(document.visibilityState === 'visible')refresh() }, 5000)
    return () => { generation.current++;listSequence.current++;clearInterval(interval) }
  }, [nodeId])

  const loadContent = async (artifact: Artifact, force = false) => {
    const key = cacheKey(artifact), requestGeneration = generation.current
    if (content[key] !== undefined && !force) return
    try {
      const text = await artifactApi.getContent(nodeId, artifact.id, artifact.version)
      if(currentNode.current !== nodeId || generation.current !== requestGeneration) return
      const latest = latestArtifacts.current.find(a => a.id === artifact.id)
      if(!latest) return
      setContent(prev => ({ ...prev, [key]: text }))
    } catch {
      if(currentNode.current !== nodeId || generation.current !== requestGeneration) return
      setError('文件读取失败，请重试')
    }
  }

  const openPreview = async (artifact: Artifact) => {
    const selection = ++selectionSequence.current
    setDocumentPreview(null)
    const requestGeneration = generation.current
    if (isDocxFile(artifact.fileName)) {
      try {
        const preview = await artifactApi.previewDocx(nodeId, artifact.id, artifact.version)
        if(currentNode.current === nodeId && generation.current === requestGeneration && selectionSequence.current === selection)setDocumentPreview(preview)
      } catch (e: any) {
        if(currentNode.current === nodeId && generation.current === requestGeneration && selectionSequence.current === selection)setError(e.response?.data?.error || 'Word 预览失败')
      }
    } else {
      loadContent(artifact)
    }
  }

  const handleSelect = async (artifact: Artifact) => {
    if (selected === artifact.id) { selectionSequence.current++;setSelected(null);setDocumentPreview(null);return }
    setSelected(artifact.id);setSelectedSnapshot(artifact);setVersions([])
    const selection = selectionSequence.current + 1, requestedNode=nodeId
    void artifactApi.versions(nodeId,artifact.id).then(rows => { if(currentNode.current===requestedNode && selectionSequence.current===selection)setVersions(rows) }).catch(() => {})
    await openPreview(artifact)
  }

  const handleDownload = async (artifact: Artifact) => {
    const blob = await artifactApi.downloadBinary(nodeId, artifact.id, artifact.version)
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = artifact.fileName.split('/').pop() || artifact.fileName
    a.click()
    URL.revokeObjectURL(url)
  }

  const handleCopy = async (artifact: Artifact) => {
    const text = content[cacheKey(artifact)]
    if(text !== undefined) await navigator.clipboard.writeText(text)
  }

  const handleUpload = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0]
    if (!file) return
    try {
      await artifactApi.upload(nodeId, file)
      refresh()
    } catch (err: any) {
      alert('上传失败: ' + (err.response?.data?.error || err.message))
    }
    e.target.value = ''
  }

  const handleDelete = async (artifact: Artifact) => {
    if (!window.confirm(`确定要删除文件 ${artifact.fileName} 吗？`)) return;
    try {
      await artifactApi.delete(nodeId, artifact.id)
      setSelected(null)
      refresh()
    } catch (err: any) {
      alert('删除失败: ' + (err.response?.data?.error || err.message))
    }
  }

  const sorted = artifacts.filter(a => a.nodeId === nodeId).sort((a, b) => a.fileName.localeCompare(b.fileName))
  const selectedArtifact = selected && selectedSnapshot?.nodeId === nodeId ? selectedSnapshot : null
  const latestSelected = sorted.find(a => a.id === selected)
  const hasNewVersion = !!(selectedArtifact && latestSelected && cacheKey(selectedArtifact) !== cacheKey(latestSelected))

  return (
    <div style={{ display: 'flex', flexDirection: 'column', height: '100%' }}>
      {/* Toolbar — 文件浏览器头部 */}
      <div style={{
        display: 'flex', justifyContent: 'space-between', alignItems: 'center',
        padding: '6px 10px', background: "var(--surface)",
        borderBottom: "1px solid var(--border)", borderRadius: '6px 6px 0 0',
      }}>
        <span style={{ fontSize: 12, color: "var(--primary)", fontWeight: 600 }}>
          📂 /workspace <span style={{ color: "var(--muted)" }}>({sorted.length})</span>
        </span>
        <div style={{ display: 'flex', gap: 6 }}>
          <button onClick={refresh}
            style={{ background: "var(--page)", color: "var(--muted)", fontSize: 11, padding: '3px 8px' }}>
            ⟳
          </button>
          <label style={{
            background: "var(--page)", color: "var(--primary)", padding: '3px 8px',
            borderRadius: 4, fontSize: 11, cursor: 'pointer',
          }}>
            ＋上传
            <input type="file" style={{ display: 'none' }} onChange={handleUpload} />
          </label>
        </div>
      </div>

      {/* File tree */}
      <div style={{
        border: "1px solid var(--border)", borderTop: 'none',
        borderRadius: selectedArtifact ? 0 : '0 0 6px 6px',
        background: "var(--surface)", maxHeight: 240, overflowY: 'auto',
      }}>
        {error && (
          <p style={{ fontSize: 12, color: "var(--danger)", padding: '10px 14px', borderBottom: "1px solid var(--border)" }}>
            {error}
          </p>
        )}
        {sorted.length === 0 && (
          <p style={{ fontSize: 12, color: "var(--muted)", padding: '14px', textAlign: 'center' }}>
            工作区为空
          </p>
        )}
        {sorted.map(a => {
          const isSel = selected === a.id
          return (
            <div
              key={a.id}
              onClick={() => handleSelect(a)}
              style={{
                display: 'flex', alignItems: 'center', gap: 8,
                padding: '6px 10px 6px 14px',
                cursor: 'pointer',
                background: isSel ? "var(--page)" : 'transparent',
                borderLeft: `2px solid ${isSel ? "var(--primary-border)" : 'transparent'}`,
                fontSize: 13,
              }}
              onMouseEnter={e => { if (!isSel) e.currentTarget.style.background = 'var(--surface-hover)' }}
              onMouseLeave={e => { if (!isSel) e.currentTarget.style.background = 'transparent' }}
            >
              <span style={{ fontSize: 15 }}>{fileIcon(a.fileType)}</span>
              <span style={{
                flex: 1, color: isSel ? "var(--text)" : "var(--text)", minWidth: 0,
                overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap',
                fontFamily: 'monospace',
              }}>
                {a.fileName}
              </span>
              <span style={{ fontSize: 10, color: "var(--muted)" }}>{formatSize(a.fileSize)}</span>
              {a.version > 1 && (
                <span style={{ fontSize: 10, color: "var(--primary)" }}>v{a.version}</span>
              )}
            </div>
          )
        })}
      </div>

      {selectedArtifact && <div style={{display:'flex',gap:8,padding:8,flexWrap:'wrap',background:'var(--surface)',color:'var(--text)'}}>
        <label>阅读版本 <select aria-label="阅读文件版本" value={selectedArtifact.version} onChange={e => {
          const version=versions.find(v=>v.version===Number(e.target.value));if(!version)return
          const snapshot={...selectedArtifact,version:version.version,fileSize:version.file_size,updatedAt:version.created_at}
          setSelectedSnapshot(snapshot);void openPreview(snapshot)
        }}>{(versions.length?versions:[{version:selectedArtifact.version}]).map(v=><option key={v.version} value={v.version}>v{v.version}</option>)}</select></label>
        <button onClick={() => void handleDownload(selectedArtifact).catch(() => setError('该版本下载失败，请重试'))}>下载 v{selectedArtifact.version}</button>
        <span>预览与下载使用同一版本</span>
      </div>}
      {hasNewVersion && latestSelected && <div role="status" style={{padding:8,color:'var(--text)',background:'var(--surface)'}}>当前阅读 v{selectedArtifact?.version}，已有 v{latestSelected.version}。<button onClick={() => { setSelectedSnapshot(latestSelected);void openPreview(latestSelected) }}>载入新版本</button></div>}
      {/* File preview */}
      {selectedArtifact && !isDocxFile(selectedArtifact.fileName) && (
        <div style={{
          border: "1px solid var(--border)", borderTop: 'none',
          borderRadius: '0 0 6px 6px', background: "var(--surface)",
          display: 'flex', flexDirection: 'column', flex: 1, minHeight: 0,
        }}>
          <div style={{
            display: 'flex', justifyContent: 'space-between', alignItems: 'center',
            padding: '6px 10px', borderBottom: "1px solid var(--border)", background: "var(--surface)",
          }}>
            <span style={{ fontSize: 11, color: "var(--primary)", fontFamily: 'monospace' }}>
              {fileIcon(selectedArtifact.fileType)} {selectedArtifact.fileName} · v{selectedArtifact.version}
              <span style={{ color: "var(--muted)", marginLeft: 8 }}>
                {lineCount(content[cacheKey(selectedArtifact)])} 行 · 更新 {formatTime(selectedArtifact.updatedAt)}
              </span>
            </span>
            <div style={{ display: 'flex', gap: 4 }}>
              <button onClick={() => handleDelete(selectedArtifact)}
                style={{ background: "var(--page)", color: "var(--danger)", border: "1px solid var(--danger-border)", fontSize: 10, padding: '2px 6px', borderRadius: 4 }}>
                删除
              </button>
              <button disabled={content[cacheKey(selectedArtifact)] === undefined} onClick={() => handleCopy(selectedArtifact)}
                style={{ background: "var(--page)", color: "var(--primary)", fontSize: 10, padding: '2px 6px', borderRadius: 4 }}>
                复制
              </button>
              <button title={`下载当前阅读的 v${selectedArtifact.version}`} onClick={() => handleDownload(selectedArtifact)}
                style={{ background: "var(--page)", color: "var(--primary)", fontSize: 10, padding: '2px 6px', borderRadius: 4 }}>
                下载
              </button>
            </div>
          </div>
          {isMarkdownFile(selectedArtifact.fileName)
            ? (
              <div style={{ overflow: 'auto', maxHeight: 420, padding: 12 }}>
                <MarkdownRenderer text={content[cacheKey(selectedArtifact)] ?? '加载中...'} />
              </div>
            )
            : (
              <div style={{ display: 'flex', overflow: 'auto', maxHeight: 360 }}>
                {/* 行号 */}
                <pre style={{
                  margin: 0, padding: '10px 8px', textAlign: 'right',
                  color: "var(--text)", fontSize: 12, lineHeight: 1.5,
                  userSelect: 'none', background: "var(--surface)",
                }}>
                  {(content[cacheKey(selectedArtifact)] ?? '').split('\n').map((_, i) => i + 1).join('\n') || '1'}
                </pre>
                {/* 内容 */}
                <pre style={{
                  margin: 0, padding: '10px 12px', flex: 1,
                  fontSize: 12, color: "var(--text)", lineHeight: 1.5,
                  whiteSpace: 'pre', fontFamily: 'monospace',
                }}>
                  {content[cacheKey(selectedArtifact)] ?? '加载中...'}
                </pre>
              </div>
            )
          }
        </div>
      )}
      {documentPreview && <DocumentPreviewModal preview={documentPreview} onClose={() => setDocumentPreview(null)} />}
    </div>
  )
}

function fileIcon(fileType: string) {
  if (fileType?.startsWith('code-python')) return '🐍'
  if (fileType?.startsWith('code-javascript')) return '🟨'
  if (fileType?.startsWith('code')) return '📄'
  if (fileType?.startsWith('document')) return '📝'
  if (fileType?.startsWith('config')) return '⚙️'
  if (fileType?.startsWith('script')) return '📜'
  return '📃'
}

function formatSize(bytes: number) {
  if (bytes < 1024) return bytes + 'B'
  if (bytes < 1048576) return Math.round(bytes / 1024) + 'KB'
  return Math.round(bytes / 1048576) + 'MB'
}

function lineCount(text?: string) {
  if (!text) return 0
  return text.split('\n').length
}

function formatTime(s: string) {
  return new Date(s).toLocaleTimeString('zh', { hour: '2-digit', minute: '2-digit', second: '2-digit' })
}

function isMarkdownFile(fileName: string) {
  const lower = fileName.toLowerCase()
  return lower.endsWith('.md') || lower.endsWith('.markdown')
}

function isDocxFile(fileName: string) {
  return fileName.toLowerCase().endsWith('.docx')
}
