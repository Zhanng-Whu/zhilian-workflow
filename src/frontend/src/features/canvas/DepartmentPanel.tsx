import React, { useState, useEffect } from 'react'
import type { AINode } from '../../shared/types'
import { nodeIdentity } from '../../shared/ui/nodeIdentity'

interface DepartmentInfo {
  id: string
  label: string
}

interface Props {
  canEdit: boolean
  onEditStart: () => void
  group: DepartmentInfo
  members: AINode[]
  onClose: () => void
  onRename: (id: string, label: string) => void
  onDelete: (id: string) => void
}

const STATUS_LABEL: Record<string, { label: string; color: string }> = {
  IDLE: { label: '待命', color: "var(--success)" },
  PROCESSING: { label: '执行中', color: "var(--primary)" },
  WAITING_INPUT: { label: '待输入', color: "var(--warning)" },
  WAITING_APPROVAL: { label: '待审批', color: "var(--violet)" },
  ERROR: { label: '异常', color: "var(--danger)" },
}

export default function DepartmentPanel({ canEdit, onEditStart, group, members, onClose, onRename, onDelete }: Props) {
  const [name, setName] = useState(group.label)
  const [editing, setEditing] = useState(false)
  useEffect(() => { if (!editing) setName(group.label) }, [group.id, group.label, editing])

  const commitName = () => {
    if (!canEdit) return
    const trimmed = name.trim()
    if (trimmed && trimmed !== group.label) onRename(group.id, trimmed)
    else setName(group.label)
  }

  const handleDelete = () => {
    const ok = window.confirm(
      `确定删除部门「${group.label}」吗？\n` +
      `部门内的 ${members.length} 个节点不会被删除，只会移出该部门。`
    )
    if (ok) onDelete(group.id)
  }

  return (
    <div style={panelWrap}>
      <div style={header}>
        <span style={{ fontSize: 13, fontWeight: 700, color: "var(--text)" }}>部门详情</span>
        <button onClick={onClose} style={closeBtn} aria-label="关闭部门详情">×</button>
      </div>

      <div style={body}>
        <section>
          <h3 style={sectionTitle}>部门名称</h3>
          <input
            value={name}
            aria-label="部门名称"
            readOnly={!canEdit}
            onFocus={() => { if (canEdit) { setEditing(true); onEditStart() } }}
            onChange={e => setName(e.target.value)}
            onBlur={() => { commitName(); setEditing(false) }}
            onKeyDown={e => { if (e.key === 'Enter') (e.target as HTMLInputElement).blur() }}
            style={nameInput}
          />
        </section>

        <section>
          <h3 style={sectionTitle}>节点数量</h3>
          <div style={countCard}>
            <span style={{ fontSize: 34, fontWeight: 800, color: "var(--text)", lineHeight: 1 }}>
              {members.length}
            </span>
            <span style={{ fontSize: 12, color: "var(--muted)", fontWeight: 600 }}>个节点</span>
          </div>
        </section>

        <section style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          <h3 style={sectionTitle}>部门成员</h3>
          {members.length === 0
            ? <p style={emptyText}>该部门暂无节点（把节点拖入部门区域即可加入）</p>
            : members.map(m => {
                const st = STATUS_LABEL[m.status] || STATUS_LABEL.IDLE
                return (
                  <div key={m.id} style={memberRow}>
                    <span style={{ fontSize: 16 }} title={nodeIdentity(m).label}>{nodeIdentity(m).mark}</span>
                    <span style={memberName}>{m.name}</span>
                    <span style={{ width: 8, height: 8, borderRadius: '50%', background: st.color, flexShrink: 0 }} />
                    <span style={{ fontSize: 11, color: st.color, fontWeight: 700, flexShrink: 0 }}>{st.label}</span>
                  </div>
                )
              })
          }
        </section>

        {canEdit && <button onClick={handleDelete} style={deleteBtn}>删除部门</button>}
      </div>
    </div>
  )
}

const panelWrap: React.CSSProperties = {
  position: 'absolute', top: 0, right: 0, bottom: 0, width: 'min(340px, 100%)',
  background: 'var(--group)',
  backdropFilter: 'blur(12px)',
  WebkitBackdropFilter: 'blur(12px)',
  borderLeft: "1px solid var(--border)",
  boxShadow: '-12px 0 36px rgba(0, 0, 0, 0.28)',
  display: 'flex', flexDirection: 'column',
  zIndex: 20,
}
const header: React.CSSProperties = {
  display: 'flex', alignItems: 'center', justifyContent: 'space-between',
  minHeight: 45, padding: '10px 16px', borderBottom: "1px solid var(--border)",
  background: "var(--surface)",
}
const closeBtn: React.CSSProperties = {
  width: 28, height: 28, padding: 0,
  background: 'transparent', color: "var(--muted)", fontSize: 18, cursor: 'pointer',
  border: 'none',
}
const body: React.CSSProperties = {
  flex: 1, minHeight: 0, overflowY: 'auto', padding: 16,
  display: 'flex', flexDirection: 'column', gap: 20,
}
const sectionTitle: React.CSSProperties = {
  fontSize: 11, fontWeight: 700, color: "var(--text)",
  marginBottom: 8,
}
const nameInput: React.CSSProperties = {
  width: '100%', boxSizing: 'border-box',
  padding: '8px 10px', fontSize: 14, fontWeight: 600, color: "var(--text)",
  background: "var(--surface)", border: "1px solid var(--border)", borderRadius: 6, outline: 'none',
}
const countCard: React.CSSProperties = {
  display: 'flex', alignItems: 'baseline', gap: 8,
  padding: '12px 14px', background: "var(--raised)",
  border: "1px solid var(--border)", borderRadius: 6,
}
const memberRow: React.CSSProperties = {
  display: 'flex', alignItems: 'center', gap: 8,
  padding: '8px 10px', background: "var(--raised)",
  border: "1px solid var(--border)", borderRadius: 6,
}
const memberName: React.CSSProperties = {
  flex: 1, minWidth: 0, fontSize: 13, fontWeight: 600, color: "var(--text)",
  overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap',
}
const emptyText: React.CSSProperties = { fontSize: 12, color: "var(--muted)", padding: '4px 0', lineHeight: 1.6 }
const deleteBtn: React.CSSProperties = {
  marginTop: 4, width: '100%', padding: '10px',
  background: "var(--raised)", color: "var(--danger)", border: "1px solid var(--danger-border)",
  borderRadius: 6, fontSize: 13, fontWeight: 700, cursor: 'pointer',
}
