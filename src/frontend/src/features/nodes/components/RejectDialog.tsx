import React from 'react'
import type { Message } from '../../../shared/types'
import MarkdownRenderer from '../../../shared/ui/MarkdownRenderer'

interface Props {
  message: Message
  fromName: string
  reason: string
  rejecting: boolean
  error?: string
  onReasonChange: (value: string) => void
  onCancel: () => void
  onSubmit: () => void
}

export default function RejectDialog({
  message, fromName, reason, rejecting, error,
  onReasonChange, onCancel, onSubmit,
}: Props) {
  return (
    <div style={dialogBackdropStyle}>
      <div style={dialogStyle} role="dialog" aria-modal="true" aria-label="驳回审批">
        <div style={{ display: 'flex', justifyContent: 'space-between', gap: 8, marginBottom: 10 }}>
          <div>
            <div style={{ fontSize: 13, color: "var(--warning)", fontWeight: 700 }}>驳回审批</div>
            <div style={{ fontSize: 11, color: "var(--muted)", marginTop: 2 }}>来自 {fromName}</div>
          </div>
          <button onClick={onCancel} disabled={rejecting} aria-label="关闭驳回审批" style={{ background: 'transparent', color: "var(--muted)", padding: '0 4px' }}>
            ✕
          </button>
        </div>
        <div style={{ maxHeight: 160, overflow: 'auto', background: "var(--surface)", border: "1px solid var(--border)", borderRadius: 6, padding: 8, marginBottom: 10 }}>
          <MarkdownRenderer text={message.content} />
        </div>
        <label style={{ fontSize: 11, color: "var(--muted)", display: 'block', marginBottom: 4 }}>
          驳回原因
        </label>
        <textarea
          disabled={rejecting}
          value={reason}
          onChange={e => onReasonChange(e.target.value)}
          rows={5}
          placeholder="说明需要 AI 修改的具体问题，例如：测试报告缺少边界用例，交付文件里还需要加入运行说明。"
          style={{ marginBottom: 10 }}
        />
        {error && <p role="alert" style={{ color: 'var(--danger)', fontSize: 12 }}>{error}</p>}
        <div style={{ display: 'flex', gap: 8 }}>
          <button onClick={onCancel} disabled={rejecting} style={{ background: "var(--page)", color: "var(--text)", flex: 1 }}>
            取消
          </button>
          <button onClick={onSubmit} disabled={rejecting} style={{ background: "var(--danger)", color: "var(--text)", flex: 1 }}>
            {rejecting ? '提交中...' : '确认驳回并通知 AI'}
          </button>
        </div>
      </div>
    </div>
  )
}

const dialogBackdropStyle: React.CSSProperties = {
  position: 'fixed',
  inset: 0,
  zIndex: 1000,
  background: 'var(--group)',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  padding: 16,
}

const dialogStyle: React.CSSProperties = {
  width: 420,
  maxWidth: 'calc(100vw - 32px)',
  background: 'var(--surface)',
  border: "1px solid var(--border)",
  borderRadius: 8,
  boxShadow: '0 20px 60px rgba(0,0,0,0.45)',
  padding: 14,
}
