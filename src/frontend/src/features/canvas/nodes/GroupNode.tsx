import React, { useEffect, useRef, useState } from 'react'
import type { NodeProps } from 'reactflow'

export default function GroupNode({ id, data }: NodeProps) {
  const [editing, setEditing] = useState(false)
  const [label, setLabel] = useState(data.label as string)
  const inputRef = useRef<HTMLInputElement>(null)

  useEffect(() => { if (editing) inputRef.current?.focus() }, [editing])

  useEffect(() => { if (!editing) setLabel(data.label) }, [data.label, editing])

  const commit = () => { data.onLabelChange?.(id, label); setEditing(false) }

  return (
    <div style={{ width: '100%', height: '100%', position: 'relative', transition: 'all 0.3s ease' }}>
      <div
        className="group-drag-handle"
        onClick={() => data.onSelect?.(id)}
        style={{
          height: 36,
          background: "var(--raised)",
          backdropFilter: 'blur(10px)',
          borderRadius: '9px 9px 0 0',
          display: 'flex', alignItems: 'center', padding: '0 16px', cursor: 'grab', userSelect: 'none',
          borderBottom: "1px solid var(--border)",
        }}
      >
        {editing
          ? <input ref={inputRef} value={label} onChange={e => setLabel(e.target.value)}
              onBlur={commit} onKeyDown={e => e.key === 'Enter' && commit()}
              onClick={e => e.stopPropagation()}
              style={{ flex: 1, background: "var(--surface)", border: "1px solid var(--border)", borderRadius: 4, color: "var(--text)", fontSize: 13, fontWeight: 600, outline: 'none', padding: '2px 6px' }} />
          : <span style={{ flex: 1, color: "var(--text)", fontSize: 13, fontWeight: 700 }}
              onDoubleClick={e => { e.stopPropagation(); if (data.canEdit) { data.onEditStart?.(); setEditing(true) } }}>
              {data.label}
            </span>
        }
        <span style={{ color: "var(--muted)", fontSize: 11, marginLeft: 6 }}
          title="拖入节点可加入部门，拖出可移除">
          {data.memberCount > 0 ? `${data.memberCount} 个节点` : '空'}
        </span>
        {data.canEdit && <span style={{ color: "var(--secondary)", fontSize: 16, cursor: 'pointer', marginLeft: 8 }}
          title="删除部门"
          onMouseDown={e => e.stopPropagation()}
          onClick={e => { e.stopPropagation(); data.onDelete?.(id) }}>×</span>}
      </div>
      <div style={{ height: 'calc(100% - 26px)' }} />
      {data.canEdit && <div
        title="拖动调整大小"
        style={{
          position: 'absolute', bottom: 3, right: 3, width: 13, height: 13,
          background: "var(--inset)", border: "1px solid var(--border)",
          borderRadius: 2, cursor: 'se-resize',
        }}
        onMouseDown={e => { e.stopPropagation(); e.preventDefault(); data.onResizeStart?.(id, e.clientX, e.clientY) }}
      />}
    </div>
  )
}
