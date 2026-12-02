import type { Artifact, Message } from '../../../shared/types'

export function parseAttachments(msg: Message) {
  if (!msg.attachments) return []
  try {
    const parsed = JSON.parse(msg.attachments)
    return Array.isArray(parsed) ? parsed.filter((x): x is string => typeof x === 'string') : []
  } catch {
    return []
  }
}

export function attachmentKey(msg: Message, fileName: string) {
  return `${msg.id}:${fileName}`
}

export function isMarkdownFile(fileName: string) {
  const lower = fileName.toLowerCase()
  return lower.endsWith('.md') || lower.endsWith('.markdown')
}

export function isDocxFile(fileName: string) {
  return fileName.toLowerCase().endsWith('.docx')
}

export function findArtifactForAttachment(artifacts: Artifact[], fileName: string) {
  const normalized = normalizeFileName(fileName)
  return artifacts.find(a => normalizeFileName(a.fileName) === normalized)
}

function normalizeFileName(fileName: string) {
  return fileName.replace(/\\/g, '/').trim()
}

export interface AttachmentReceipt { nodeId: string; artifactId: string; fileName: string; version: number; sha256: string }
export function receiptForAttachment(msg: Message, fileName: string): AttachmentReceipt | null {
  if (!msg.artifactManifestJson) {
    if ((msg.instructionRevision || 0) > 0) throw new Error('附件缺少指定版本收据，请重新提交')
    return null
  }
  const manifest: unknown = JSON.parse(msg.artifactManifestJson)
  if (!Array.isArray(manifest)) throw new Error('附件版本收据无效')
  const receipt = manifest.find((v: AttachmentReceipt) => v.fileName === fileName && v.nodeId === msg.toNodeId)
  if (!receipt || !Number.isInteger(receipt.version) || receipt.version < 1 || !receipt.artifactId || !receipt.sha256) throw new Error('附件版本收据无效')
  return receipt
}
