import { useEffect } from 'react'
import type { DocxPreview } from '../../../shared/api/client'

interface Props {
  preview: DocxPreview
  onClose: () => void
}

export default function DocumentPreviewModal({ preview, onClose }: Props) {
  useEffect(() => {
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', handleKeyDown)
    return () => window.removeEventListener('keydown', handleKeyDown)
  }, [onClose])

  return (
    <div
      role="presentation"
      onMouseDown={event => { if (event.target === event.currentTarget) onClose() }}
      style={overlayStyle}
    >
      <section role="dialog" aria-modal="true" aria-label={`预览 ${preview.fileName}`} style={dialogStyle}>
        <header style={headerStyle}>
          <div style={{ minWidth: 0 }}>
            <div style={{ fontSize: 14, fontWeight: 700, color: "var(--text)" }}>Word 文档预览</div>
            <div style={fileNameStyle}>{preview.fileName}</div>
          </div>
          <button type="button" aria-label="关闭预览" title="关闭" onClick={onClose} style={closeButtonStyle}>×</button>
        </header>
        <div style={viewportStyle}>
          <article style={pageStyle}>
            {preview.blocks.length === 0 && <p style={{ color: "var(--primary)" }}>文档中没有可预览的文字内容。</p>}
            {preview.blocks.map((block, index) => {
              if (block.type === 'table') {
                return (
                  <div key={index} style={{ overflowX: 'auto', margin: '16px 0' }}>
                    <table style={tableStyle}>
                      <tbody>
                        {block.rows.map((row, rowIndex) => (
                          <tr key={rowIndex}>
                            {row.map((cell, cellIndex) => {
                              const Cell = rowIndex === 0 ? 'th' : 'td'
                              return <Cell key={cellIndex} style={cellStyle(rowIndex === 0)}>{cell}</Cell>
                            })}
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )
              }
              if (block.type === 'heading') {
                const level = Math.min(3, Math.max(1, block.level || 1))
                const Heading = `h${level}` as 'h1' | 'h2' | 'h3'
                return <Heading key={index} style={headingStyle(level)}>{block.text}</Heading>
              }
              return <p key={index} style={paragraphStyle}>{block.text}</p>
            })}
          </article>
        </div>
      </section>
    </div>
  )
}

const overlayStyle: React.CSSProperties = {
  position: 'fixed', inset: 0, zIndex: 2000, display: 'flex', alignItems: 'center', justifyContent: 'center',
  padding: 24, background: 'var(--group)',
}

const dialogStyle: React.CSSProperties = {
  width: 'min(920px, 96vw)', height: 'min(86vh, 920px)', minHeight: 320,
  display: 'flex', flexDirection: 'column', overflow: 'hidden',
  background: "var(--page)", border: "1px solid var(--border)", borderRadius: 6,
  boxShadow: '0 24px 64px rgba(15, 23, 42, 0.32)',
}

const headerStyle: React.CSSProperties = {
  height: 64, flex: '0 0 64px', display: 'flex', alignItems: 'center', justifyContent: 'space-between',
  gap: 16, padding: '0 16px 0 20px', background: "var(--surface)", borderBottom: "1px solid var(--border)",
}

const fileNameStyle: React.CSSProperties = {
  marginTop: 3, fontSize: 12, color: "var(--primary)", overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap',
}

const closeButtonStyle: React.CSSProperties = {
  width: 34, height: 34, flex: '0 0 34px', border: "1px solid var(--border)", borderRadius: 4,
  background: "var(--surface)", color: "var(--primary)", fontSize: 24, lineHeight: 1, cursor: 'pointer',
}

const viewportStyle: React.CSSProperties = {
  flex: 1, minHeight: 0, overflow: 'auto', padding: '28px clamp(12px, 4vw, 44px)',
}

const pageStyle: React.CSSProperties = {
  width: 'min(760px, 100%)', minHeight: '100%', margin: '0 auto', padding: '48px clamp(24px, 6vw, 68px)',
  boxSizing: 'border-box', background: "var(--surface)", color: "var(--text)", boxShadow: '0 2px 12px rgba(15, 23, 42, 0.12)',
  fontFamily: 'SimSun, Songti SC, serif', fontSize: 16, lineHeight: 1.75,
}

const paragraphStyle: React.CSSProperties = { margin: '0 0 12px', textAlign: 'justify', whiteSpace: 'pre-wrap' }
const headingStyle = (level: number): React.CSSProperties => ({
  margin: level === 1 ? '0 0 24px' : '24px 0 12px', textAlign: level === 1 ? 'center' : 'left',
  fontFamily: 'SimHei, Heiti SC, sans-serif', fontWeight: 700,
  fontSize: level === 1 ? 24 : level === 2 ? 20 : 18,
})
const tableStyle: React.CSSProperties = { width: '100%', borderCollapse: 'collapse', fontSize: 14 }
const cellStyle = (header: boolean): React.CSSProperties => ({
  border: "1px solid var(--border)", padding: '7px 9px', textAlign: 'left',
  background: header ? "var(--surface)" : "var(--surface)", fontWeight: header ? 700 : 400,
})
