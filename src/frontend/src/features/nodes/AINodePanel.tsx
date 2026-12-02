import React, { useState, useEffect, useRef } from 'react'
import type { AINode, AIEdge, Account } from '../../shared/types'
import { useOrganizationCapabilities } from '../../shared/auth/OrganizationCapabilitiesContext'
import { boardRevision } from '../canvas/boardApi'
import { getRequestScope } from '../../shared/api/scope'
import { nodeApi, accountApi } from '../../shared/api/client'
import WorkspaceViewer from '../workspace/WorkspaceViewer'
import ContextViewer from '../context/ContextViewer'
import MemoryViewer from '../memory/MemoryViewer'
import AINodeConversationHistory from './AINodeConversationHistory'
import { useNodeRead } from '../../shared/hooks/useNodeRead'
import { useMessageHistory } from '../chat/useMessageHistory'
import AIInternalConversation from './AIInternalConversation'
import AINodeWorkflow from './AINodeWorkflow'
import { nodeIdentity } from '../../shared/ui/nodeIdentity'
import {
  RESPONSIBILITY_PRESETS,
  expandLegacyResponsibility,
  type ResponsibilityPreset,
} from './responsibilityPresets'

interface Props {
  node: AINode
  nodes: AINode[]
  edges: AIEdge[]
  onNodeUpdate: (node: AINode) => void
  onNodeDelete: (nodeId: string) => void
}

type Tab = 'info' | 'workspace' | 'memory' | 'context'
type PanelView = 'operations' | 'history' | 'workflow' | 'internal'

const STATUS_META: Record<string, { label: string; phase: string; detail: string; color: string; bg: string; border: string }> = {
  IDLE: {
    label: '待命',
    phase: '可接收任务',
    detail: '当前没有未处理执行，可以接收真人或上级 AI 的新任务。',
    color: "var(--success)",
    bg: '#ecfdf5',
    border: "var(--success-border)",
  },
  PROCESSING: {
    label: '执行中',
    phase: '正在调用 AI',
    detail: '节点正在读取上下文、调用工具或向其他节点发送消息。',
    color: "var(--primary)",
    bg: '#eff6ff',
    border: "var(--primary-border)",
  },
  WAITING_INPUT: {
    label: '待输入',
    phase: '需要补充信息',
    detail: '任务被阻塞，等待真人或上级节点提供额外信息。',
    color: "var(--warning)",
    bg: '#fffbeb',
    border: "var(--warning-border)",
  },
  WAITING_APPROVAL: {
    label: '待审批',
    phase: '等待人工确认',
    detail: '节点已经提交成果，等待真人批准或驳回。',
    color: "var(--violet)",
    bg: '#f5f3ff',
    border: "var(--border)",
  },
  ERROR: {
    label: '异常',
    phase: '执行失败',
    detail: '节点执行过程中出现错误，需要查看系统错误消息或责任人介入。',
    color: "var(--danger)",
    bg: '#fef2f2',
    border: "var(--border)",
  },
}

function responsibilityForNode(node: AINode): string {
  return expandLegacyResponsibility(node.prompt || '')
    .split('{{nodeName}}').join(node.name)
    .split('{{departmentName}}').join(node.departmentName || node.departmentId || '未分配部门')
}

export default function AINodePanel({ node, nodes, edges, onNodeUpdate, onNodeDelete }: Props) {
  const { can } = useOrganizationCapabilities()
  const canEdit = can('board.edit')
  const canStop = can('task.stop.any') || (can('task.stop.own') && node.ownerAccountId === getRequestScope().accountId)
  const editRevision = useRef<number>()
  const deleteRevision = useRef<number>()
  const beginEdit = () => { if (editRevision.current === undefined) editRevision.current = boardRevision() }
  const [activeView, setActiveView] = useState<PanelView>('operations')
  const [tab, setTab] = useState<Tab>('info')
  const [editName, setEditName] = useState(node.name)
  const [responsibilityPrompt, setResponsibilityPrompt] = useState(() => responsibilityForNode(node))
  const [presetOpen, setPresetOpen] = useState(false)
  const [presetSearch, setPresetSearch] = useState('')
  const [presetCategory, setPresetCategory] = useState('全部')
  const [stopping, setStopping] = useState(false)
  const [saving, setSaving] = useState(false)
  const [confirmDelete, setConfirmDelete] = useState(false)
  const [deleteError, setDeleteError] = useState<string | null>(null)
  const [accounts, setAccounts] = useState<Account[]>([])
  const history = useMessageHistory('', node.id, activeView === 'history')
  const memory = useNodeRead(node.id, activeView === 'internal', nodeApi.getMemory, '执行记录同步中断，已保留上次内容')
  const workflow = useNodeRead(node.id, activeView === 'workflow', nodeApi.getWorkflow, '工作流同步中断，已保留上次内容')

  // 只在切换到不同节点时重置输入框，避免轮询/WebSocket 推送覆盖用户正在编辑的内容
  useEffect(() => {
    setActiveView('operations')
    setTab('info')
    setEditName(node.name)
    setResponsibilityPrompt(responsibilityForNode(node))
    setPresetOpen(false)
    setPresetSearch('')
    setPresetCategory('全部')
    setConfirmDelete(false)
  }, [node.id])

  useEffect(() => { if (editRevision.current === undefined) { setEditName(node.name); setResponsibilityPrompt(responsibilityForNode(node)) } }, [node.name, node.prompt, node.departmentName])

  useEffect(() => { const load = () => { accountApi.getAll().then(setAccounts).catch(() => {}) }; load(); window.addEventListener('coworker-members-changed', load); return () => window.removeEventListener('coworker-members-changed', load) }, [])

  const handleOwnerChange = async (accountId: string) => {
    if (!canEdit) return
    if (!accountId) {
      alert('AI 节点必须指定责任人')
      return
    }
    try {
      const updated = await nodeApi.update(node.id, { ownerAccountId: accountId })
      onNodeUpdate(updated)
    } catch (e: any) {
      alert('设置责任人失败：' + (e.response?.data?.error || e.message))
    }
  }

  const handleCreateAccount = () => {
    window.dispatchEvent(new CustomEvent('coworker-manage-members'))
  }

  const connectedEdges = edges.filter(
    e => e.sourceNodeId === node.id || e.targetNodeId === node.id
  )
  const status = STATUS_META[node.status] || STATUS_META.IDLE
  const departmentLabel = node.departmentName || node.departmentId
  const hasOwner = Boolean(node.ownerAccountId)
  const presetCategories = ['全部', ...Array.from(new Set(RESPONSIBILITY_PRESETS.map(item => item.category)))]
  const filteredPresets = RESPONSIBILITY_PRESETS.filter(item => {
    const inCategory = presetCategory === '全部' || item.category === presetCategory
    const query = presetSearch.trim().toLowerCase()
    return inCategory && (!query || `${item.name} ${item.summary} ${item.category}`.toLowerCase().includes(query))
  })

  const applyPreset = (preset: ResponsibilityPreset) => {
    if (!canEdit) return
    beginEdit()
    if (responsibilityPrompt.trim() && !window.confirm('应用预设会覆盖当前节点职责，是否继续？')) return
    const content = preset.content
      .split('{{nodeName}}').join(editName.trim() || node.name)
      .split('{{departmentName}}').join(departmentLabel || '未分配部门')
    setResponsibilityPrompt(content)
    setPresetOpen(false)
  }

  const handleSave = async () => {
    if (!canEdit) return
    setSaving(true)
    try {
      const updated = await nodeApi.update(node.id, {
        name: editName,
        prompt: responsibilityPrompt.trim(),
      }, editRevision.current)
      editRevision.current = undefined
      onNodeUpdate(updated)
    } catch (error: any) {
      editRevision.current = undefined
      setEditName(node.name); setResponsibilityPrompt(responsibilityForNode(node))
      alert(error.response?.data?.error || '保存失败，本次修改未保存')
    } finally {
      setSaving(false)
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
      setDeleteError(e.response?.data?.error || '删除失败，请检查 Docker 服务是否正常')
      setConfirmDelete(false)
    }
  }

  return (
    <div className="ai-panel-shell">
      <nav className="ai-panel-nav" aria-label="AI 节点功能">
        <button type="button" className="ai-panel-tab" aria-selected={activeView === 'operations'} onClick={() => setActiveView('operations')}>
          <span className="ai-panel-tab-icon" aria-hidden="true">01</span>
          <span>节点操作</span>
        </button>
        <button type="button" className="ai-panel-tab" aria-selected={activeView === 'history'} onClick={() => setActiveView('history')}>
          <span className="ai-panel-tab-icon" aria-hidden="true">02</span>
          <span>对话历史</span>
        </button>
        <button type="button" className="ai-panel-tab" aria-selected={activeView === 'workflow'} onClick={() => setActiveView('workflow')}>
          <span className="ai-panel-tab-icon" aria-hidden="true">03</span>
          <span>工作流</span>
        </button>
        <button type="button" className="ai-panel-tab" aria-selected={activeView === 'internal'} onClick={() => setActiveView('internal')}>
          <span className="ai-panel-tab-icon" aria-hidden="true">04</span>
          <span>内部对话</span>
        </button>
      </nav>

      {activeView === 'operations' && <div className="ai-panel-operation">
      <div style={{ display: 'flex', borderBottom: "1px solid var(--border)", background: "var(--surface)" }}>
        {(['info', 'workspace', 'memory', 'context'] as Tab[]).map(t => (
          <button
            key={t}
            onClick={() => setTab(t)}
            style={{
              flex: 1,
              background: tab === t ? "var(--surface)" : 'transparent',
              color: tab === t ? "var(--primary)" : "var(--primary)",
              borderBottom: tab === t ? "2px solid var(--primary-border)" : '2px solid transparent',
              borderRadius: 0,
              padding: '9px 0',
              fontSize: 12,
              fontWeight: tab === t ? 700 : 500,
            }}
          >
            {t === 'info' ? '信息' : t === 'workspace' ? '节点文件' : t === 'memory' ? '记忆' : '上下文'}
          </button>
        ))}
      </div>

      <div style={{ flex: 1, overflowY: 'auto', padding: 16, background: "var(--surface)" }}>
        {tab === 'info' && (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
            {/* Status */}
            <section style={sectionCard}>
              <h3 style={sectionTitle}>身份信息</h3>
              <div style={{
                display: 'flex',
                gap: 10,
                alignItems: 'flex-start',
                padding: 10,
                marginBottom: 12,
                background: status.bg,
                border: `1px solid ${status.border}`,
                borderRadius: 8,
              }}>
                <div style={{
                  width: 10,
                  height: 10,
                  borderRadius: '50%',
                  background: status.color,
                  marginTop: 5,
                  boxShadow: `0 0 0 3px ${status.color}22`,
                  animation: node.status === 'PROCESSING' ? 'pulse 1.2s ease infinite' : 'none',
                }} />
                <div style={{ minWidth: 0 }}>
                  <div style={{ display: 'flex', alignItems: 'baseline', gap: 6 }}>
                    <span style={{ fontSize: 13, color: status.color, fontWeight: 800 }}>
                      {status.label}
                    </span>
                    <span style={{ fontSize: 11, color: "var(--primary)", fontWeight: 700 }}>
                      {status.phase}
                    </span>
                  </div>
                  <div style={{ marginTop: 3, fontSize: 11, color: "var(--primary)", lineHeight: 1.5 }}>
                    {status.detail}
                  </div>
                </div>
              </div>
              <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 10 }}>
                <span style={pillStyle('#8b5cf6')}>AI 节点</span>
                {departmentLabel && (
                  <span style={pillStyle('#2563eb')}>所属：{departmentLabel}</span>
                )}
                {responsibilityPrompt.trim() && <span style={pillStyle('#059669')}>已配置职责</span>}
              </div>
              <button type="button" disabled={stopping || !canStop} onClick={async () => { if (!confirm('停止此节点当前执行和待处理任务？')) return; setStopping(true); try { await nodeApi.stop(node.id); onNodeUpdate(await nodeApi.get(node.id)) } catch (exception: any) { alert(exception.response?.data?.error || '停止节点失败') } finally { setStopping(false) } }} style={{ marginBottom: 12, background: "var(--surface)", color: "var(--danger)" }}>{stopping ? '正在停止…' : '停止节点任务'}</button>
              <label style={labelStyle}>节点名称</label>
              <input
                value={editName}
                readOnly={!canEdit}
                onChange={e => { beginEdit(); setEditName(e.target.value) }}
                style={{ marginBottom: 8 }}
              />
            </section>

            {/* 故障告警 */}
            {node.status === 'ERROR' && (
              <section style={{ ...sectionCard, background: "var(--surface)", border: "1px solid var(--border)" }}>
                <h3 style={{ ...sectionTitle, color: "var(--danger)" }}>⚠ 故障原因</h3>
                <div style={{
                  fontSize: 12, color: "var(--danger)", lineHeight: 1.6,
                  background: "var(--surface)", border: "1px solid var(--border)", borderRadius: 6,
                  padding: '8px 10px', whiteSpace: 'pre-wrap', wordBreak: 'break-word',
                  maxHeight: 220, overflow: 'auto',
                }}>
                  {node.lastError || '未知错误（无详细信息）'}
                </div>
                {node.lastErrorAt && (
                  <div style={{ fontSize: 10, color: "var(--danger)", marginTop: 6 }}>
                    发生于 {new Date(node.lastErrorAt).toLocaleString('zh')}
                  </div>
                )}
                <button
                  onClick={() => setActiveView('workflow')}
                  style={{
                    marginTop: 10, width: '100%', background: hasOwner ? "var(--danger)" : "var(--page)",
                    color: hasOwner ? "var(--text)" : "var(--primary)",
                    border: 'none', borderRadius: 6, padding: '8px 0', fontSize: 13, cursor: 'pointer',
                  }}
                >
                  查看失败任务与下一步
                </button>
              </section>
            )}

            {/* Responsibility */}
            <section style={sectionCard}>
              <h3 style={sectionTitle}>节点职责</h3>
              <div style={{ position: 'relative', marginBottom: 10 }}>
                <textarea
                  value={responsibilityPrompt}
                  readOnly={!canEdit}
                  onChange={e => { beginEdit(); setResponsibilityPrompt(e.target.value) }}
                  rows={10}
                  placeholder="说明该节点的核心目标、主要职责、工作边界、交付要求和升级条件。"
                  style={{ minHeight: 210, lineHeight: 1.6, paddingBottom: 42, resize: 'vertical' }}
                />
                <button
                  type="button"
                  title="选择节点职责预设"
                  aria-label="选择节点职责预设"
                  disabled={!canEdit}
                  onClick={() => setPresetOpen(true)}
                  style={presetTriggerStyle}
                >
                  ✦ 预设
                </button>
              </div>
              <button
                onClick={handleSave}
                disabled={saving || !canEdit}
                style={primaryButton}
              >
                {saving ? '保存中...' : '保存'}
              </button>
            </section>

            {/* 责任人 */}
            <section style={sectionCard}>
              <h3 style={sectionTitle}>责任人</h3>
              <p style={{ fontSize: 11, color: "var(--muted)", margin: '0 0 8px' }}>
                该 AI 出问题时优先由此责任人负责处理。
              </p>
              <div style={{ display: 'flex', gap: 8 }}>
                <select
                  disabled={!canEdit}
                  value={node.ownerAccountId || ''}
                  onChange={e => {
                    if (e.target.value === '__new__') handleCreateAccount()
                    else handleOwnerChange(e.target.value)
                  }}
                  style={{ flex: 1 }}
                >
                  <option value="" disabled>— 必须指定责任人 —</option>
                  {accounts.map(a => (
                    <option key={a.id} value={a.id}>{a.name}</option>
                  ))}
                  <option value="__new__">＋ 管理空间成员…</option>
                </select>
              </div>
            </section>

            {/* Connections */}
            <section style={sectionCard}>
              <h3 style={sectionTitle}>连线信息</h3>
              {connectedEdges.length === 0
                ? <p style={emptyText}>暂无连线</p>
                : connectedEdges.map(e => {
                  const otherId = e.sourceNodeId === node.id ? e.targetNodeId : e.sourceNodeId
                  const other = nodes.find(n => n.id === otherId)
                  return (
                    <div key={e.id} style={tagStyle}>
                      <span title={nodeIdentity(other).label}>{nodeIdentity(other).mark}</span>
                      <span style={{ flex: 1 }}>{other?.name || otherId}</span>
                    </div>
                  )
                })
              }
            </section>

            {/* Delete */}
            <section style={dangerSection}>
              <h3 style={{ ...sectionTitle, color: "var(--danger)" }}>危险操作</h3>
              <button
                disabled={!canEdit}
                onClick={handleDelete}
                style={confirmDelete ? dangerButtonConfirm : dangerButton}
              >
                {confirmDelete ? '再次点击确认删除' : '删除节点'}
              </button>
              {deleteError && (
                <p style={{ fontSize: 11, color: "var(--danger)", marginTop: 6, lineHeight: 1.4 }}>
                  {deleteError}
                </p>
              )}
            </section>
          </div>
        )}

        {tab === 'workspace' && <WorkspaceViewer nodeId={node.id} />}
        {tab === 'memory' && <MemoryViewer nodeId={node.id} />}
        {tab === 'context' && <ContextViewer nodeId={node.id} />}
      </div>
      </div>}

      {activeView === 'history' && (
        <AINodeConversationHistory
          node={node}
          nodes={nodes}
          history={history}
        />
      )}

      {activeView === 'internal' && (
        <AIInternalConversation
          node={node}
          messages={memory.data?.triggerMessages || []}
          memory={memory.data}
          error={memory.error}
          loading={memory.loading}
        />
      )}

      {activeView === 'workflow' && (
        <AINodeWorkflow
          node={node}
          nodes={nodes}
          workflow={workflow.data?.nodeId === node.id ? workflow.data : null}
          error={workflow.error}
          loading={workflow.loading}
        />
      )}

      {presetOpen && (
        <div
          role="presentation"
          onMouseDown={event => {
            if (event.target === event.currentTarget) setPresetOpen(false)
          }}
          style={modalBackdropStyle}
        >
          <div role="dialog" aria-modal="true" aria-label="选择节点职责预设" style={presetDialogStyle}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 10, marginBottom: 12 }}>
              <div style={{ minWidth: 0, flex: 1 }}>
                <div style={{ fontSize: 14, fontWeight: 800, color: "var(--text)" }}>选择职责预设</div>
                <div style={{ marginTop: 2, fontSize: 11, color: "var(--primary)" }}>应用后会填入完整文本，并可继续编辑</div>
              </div>
              <button type="button" title="关闭" aria-label="关闭" onClick={() => setPresetOpen(false)} style={closeButtonStyle}>×</button>
            </div>
            <input
              autoFocus
              value={presetSearch}
              onChange={event => setPresetSearch(event.target.value)}
              placeholder="搜索职责预设"
              style={{ marginBottom: 10 }}
            />
            <div style={{ display: 'flex', gap: 6, overflowX: 'auto', paddingBottom: 8 }}>
              {presetCategories.map(category => (
                <button
                  key={category}
                  type="button"
                  onClick={() => setPresetCategory(category)}
                  style={{
                    flex: '0 0 auto', padding: '5px 9px', fontSize: 11, borderRadius: 6,
                    border: `1px solid ${presetCategory === category ? "var(--primary-border)" : "var(--border)"}`,
                    background: presetCategory === category ? "var(--surface)" : "var(--surface)",
                    color: presetCategory === category ? "var(--primary)" : "var(--primary)",
                  }}
                >
                  {category}
                </button>
              ))}
            </div>
            <div style={{ overflowY: 'auto', minHeight: 0, borderTop: "1px solid var(--border)" }}>
              {filteredPresets.map(preset => (
                <button key={preset.id} type="button" onClick={() => applyPreset(preset)} style={presetItemStyle}>
                  <span style={{ display: 'block', fontSize: 12, fontWeight: 800, color: "var(--text)" }}>{preset.name}</span>
                  <span style={{ display: 'block', marginTop: 3, fontSize: 11, lineHeight: 1.5, color: "var(--primary)" }}>{preset.summary}</span>
                </button>
              ))}
              {filteredPresets.length === 0 && <div style={{ padding: 24, textAlign: 'center', fontSize: 12, color: "var(--muted)" }}>没有匹配的预设</div>}
            </div>
          </div>
        </div>
      )}
    </div>
  )
}

const sectionTitle: React.CSSProperties = {
  fontSize: 12,
  fontWeight: 700,
  color: "var(--primary)",
  marginBottom: 10,
  letterSpacing: 0,
}
const sectionCard: React.CSSProperties = {
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 8,
  padding: 14,
  boxShadow: '0 1px 2px rgba(15,23,42,0.04)',
}
const dangerSection: React.CSSProperties = {
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 8,
  padding: 14,
}
const primaryButton: React.CSSProperties = {
  background: "var(--primary)",
  color: "var(--on-accent)",
  width: '100%',
  fontWeight: 700,
  borderRadius: 6,
}
const dangerButton: React.CSSProperties = {
  background: "var(--surface)",
  color: "var(--danger)",
  border: "1px solid var(--border)",
  width: '100%',
  fontWeight: 700,
  borderRadius: 6,
}
const dangerButtonConfirm: React.CSSProperties = {
  background: "var(--danger)",
  color: "var(--on-accent)",
  border: "1px solid var(--danger-border)",
  width: '100%',
  fontWeight: 700,
  borderRadius: 6,
}
const emptyText: React.CSSProperties = { fontSize: 12, color: "var(--primary)", padding: '4px 0' }
const labelStyle: React.CSSProperties = { fontSize: 11, color: "var(--primary)", display: 'block', marginBottom: 5, fontWeight: 600 }
const presetTriggerStyle: React.CSSProperties = {
  position: 'absolute', right: 8, bottom: 8,
  width: 70, height: 28, padding: 0,
  border: "1px solid var(--primary-border)", borderRadius: 6,
  background: "var(--surface)", color: "var(--primary)",
  fontSize: 11, fontWeight: 800,
}
const modalBackdropStyle: React.CSSProperties = {
  position: 'fixed', inset: 0, zIndex: 1000,
  display: 'flex', alignItems: 'center', justifyContent: 'center',
  padding: 16, background: 'var(--inset)',
}
const presetDialogStyle: React.CSSProperties = {
  display: 'flex', flexDirection: 'column',
  width: 'min(520px, 100%)', maxHeight: 'min(680px, calc(100vh - 32px))',
  padding: 16, overflow: 'hidden',
  background: "var(--surface)", border: "1px solid var(--border)", borderRadius: 8,
  boxShadow: '0 18px 48px rgba(15, 23, 42, 0.22)',
}
const closeButtonStyle: React.CSSProperties = {
  width: 30, height: 30, padding: 0,
  border: "1px solid var(--border)", borderRadius: 6,
  background: "var(--surface)", color: "var(--primary)", fontSize: 20, lineHeight: 1,
}
const presetItemStyle: React.CSSProperties = {
  display: 'block', width: '100%', padding: '10px 4px',
  textAlign: 'left', border: 'none', borderBottom: "1px solid var(--border)", borderRadius: 0,
  background: "var(--surface)", whiteSpace: 'normal',
}
const tagStyle: React.CSSProperties = {
  display: 'flex', alignItems: 'center', gap: 6,
  padding: '6px 8px',
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 6,
  marginBottom: 6,
  fontSize: 13,
  color: "var(--primary)",
}

function pillStyle(color: string): React.CSSProperties {
  return {
    maxWidth: '100%',
    overflow: 'hidden',
    textOverflow: 'ellipsis',
    whiteSpace: 'nowrap',
    fontSize: 11,
    color,
    background: color + '14',
    border: `1px solid ${color}28`,
    borderRadius: 999,
    padding: '2px 8px',
    fontWeight: 700,
  }
}
