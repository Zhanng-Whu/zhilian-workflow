import { useOrganizationCapabilities } from '../../shared/auth/OrganizationCapabilitiesContext'
import { boardRevision } from '../canvas/boardApi'
import { scopedStorageKey } from '../../shared/api/scope'
import React, { useState, useEffect, useRef } from 'react'
import type { AINode, AIEdge, Message, CanvasGenerationResult } from '../../shared/types'
import { canvasApi } from '../../shared/api/client'
import MarkdownRenderer from '../../shared/ui/MarkdownRenderer'
import { nodeIdentity } from '../../shared/ui/nodeIdentity'
import { useMessageHistory } from '../chat/useMessageHistory'
import { useMessageScroll } from '../chat/useMessageScroll'
import { MessagePageControls } from '../chat/MessagePageControls'

interface Props {
  nodes: AINode[]
  edges: AIEdge[]
  onCanvasGenerated: (result: CanvasGenerationResult) => void
  subscribeToTopic: (topic: string) => () => void
  embedded?: boolean
  fullPage?: boolean
  initialMode?: PanelMode
  hideModeSwitch?: boolean
}

interface CanvasGenerationProgress {
  requestId: string
  phase: string
  detail: string
  progress: number
  status: 'RUNNING' | 'SUCCESS' | 'FAILED'
  timestamp: number
}

const TYPE_STYLE: Record<string, { label: string; color: string }> = {
  CHAT:             { label: '消息',     color: "var(--primary)" },
  HELP_REQUEST:     { label: '求助',     color: "var(--violet)" },
  APPROVAL_REQUEST: { label: '审批请求', color: "var(--warning)" },
  APPROVAL_RESULT:  { label: '审批结果', color: "var(--success)" },
  SYSTEM_ERROR:     { label: '错误',     color: "var(--danger)" },
}

type PanelMode = 'activity' | 'create' | 'optimize'

// 「创造」面板内容的本地持久化键：让收起/展开、切换模式、刷新页面后输入与结果都不丢失
const CREATE_DRAFT_BASE = 'coworker-autocreate-draft'
const CREATE_RESULT_BASE = 'coworker-autocreate-result'

const GENERATION_PHASES = [
  { label: '读取当前画布', detail: '整理现有节点、连线和部门结构', at: 0, progress: 8 },
  { label: '生成结构方案', detail: 'AI 根据目标规划节点、部门和职责', at: 1200, progress: 24 },
  { label: '约束审查', detail: '检查真人入口、部门人数和管理岗职责', at: 4500, progress: 48 },
  { label: '布局审查', detail: '调整节点坐标，避免部门和连线拥挤', at: 8000, progress: 68 },
  { label: '应用到画布', detail: '创建节点、连线、工作区和部门', at: 12000, progress: 84 },
  { label: '同步前端状态', detail: '刷新画布并订阅新节点状态', at: 15000, progress: 94 },
]

export default function ActivityFeed({ nodes, edges, onCanvasGenerated, subscribeToTopic, embedded = false, fullPage = false, initialMode = 'activity', hideModeSwitch = false }: Props) {
  const [open, setOpen] = useState(fullPage)
  const [mode, setMode] = useState<PanelMode>(initialMode)
  const history = useMessageHistory('', '', mode === 'activity')
  const { messages, error: loadError } = history
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const scroll = useMessageScroll(messages, String(history.viewRevision))
  const scrollRef = scroll.ref

  // 保留所选消息；加载历史不强制跳到列表底部
  useEffect(() => {
    if (messages.length > 0 && (!selectedId || !messages.some(m => m.id === selectedId))) {
      setSelectedId(messages[messages.length - 1].id)
    }
  }, [messages, selectedId])

  const nodeName = (id: string) => nodes.find(n => n.id === id)?.name || id.slice(0, 6)
  const nodeIcon = (id: string) => nodeIdentity(nodes.find(n => n.id === id)).mark

  const selected = messages.find(m => m.id === selectedId) || messages[messages.length - 1]
  const selectedType = selected ? TYPE_STYLE[selected.type] || TYPE_STYLE.CHAT : TYPE_STYLE.CHAT
  const title = mode === 'activity'
    ? '协作活动流'
    : mode === 'create'
      ? 'AI 一键创造'
      : '提示词优化'

  return (
    <div className={fullPage ? 'activity-workspace' : undefined} style={{
      position: embedded || fullPage ? 'relative' : 'absolute',
      ...(!embedded && !fullPage ? { top: 12, right: 12, bottom: 12 } : {}),
      width: embedded || fullPage ? '100%' : (open ? 430 : 210),
      height: fullPage ? '100%' : undefined, maxWidth: '100%',
      zIndex: 8, pointerEvents: 'none', transition: 'width .2s ease',
    }}>
      <div style={{
        height: fullPage ? '100%' : open ? (embedded ? 520 : '100%') : 'auto', pointerEvents: 'auto', overflow: 'hidden',
        background: "var(--raised)",
        border: embedded ? "1px solid var(--border)" : "1px solid var(--border)",
        borderRadius: 10,
        boxShadow: embedded ? 'none' : '-10px 8px 32px rgba(15,23,42,0.18)',
      }}>
        {/* Header */}
        <div
          onClick={() => { if (!fullPage) setOpen(o => !o) }}
          style={{
            display: 'flex', flexDirection: embedded && open ? 'column' : 'row',
            alignItems: embedded && open ? 'stretch' : 'center', justifyContent: 'space-between', gap: 8,
            padding: '8px 14px', cursor: 'pointer', userSelect: 'none',
          }}
        >
          <div style={{ display: 'flex', flexDirection: embedded && open ? 'column' : 'row', alignItems: embedded && open ? 'stretch' : 'center', gap: 8 }}>
            <span style={{ fontSize: 12, fontWeight: 600, color: embedded ? "var(--text)" : "var(--primary)" }}>
              {title}
              <span style={{ color: "var(--muted)" }}> (已加载 {messages.length})</span>
            </span>
            {open && !hideModeSwitch && <div style={modeSwitchStyle} onClick={e => e.stopPropagation()}>
              <button type="button" onClick={() => setMode('activity')} style={modeButtonStyle(mode === 'activity')}>
                活动
              </button>
              <button type="button" onClick={() => setMode('create')} style={modeButtonStyle(mode === 'create')}>
                创造
              </button>
              <button type="button" onClick={() => setMode('optimize')} style={modeButtonStyle(mode === 'optimize')}>
                提示词优化
              </button>
            </div>}
          </div>
          {!fullPage && <span style={{ color: "var(--primary)", fontSize: 12 }}>{open ? '收起' : '展开'}</span>}
        </div>

        {/* Feed */}
        {open && (
          mode === 'activity' ? (
            <ActivityPanel
              messages={messages}
              loadError={loadError}
              selected={selected}
              selectedType={selectedType}
              setSelectedId={setSelectedId}
              scrollRef={scrollRef}
              onScroll={scroll.onScroll}
              controls={<MessagePageControls history={history} />}
              nodeIcon={nodeIcon}
              nodeName={nodeName}
            />
          ) : mode === 'create' ? (
          <AutoCreatePanel onCanvasGenerated={onCanvasGenerated} subscribeToTopic={subscribeToTopic} />
          ) : (
            <PromptOptimizerPanel nodes={nodes} edges={edges} />
          )
        )}
      </div>
    </div>
  )
}

function ActivityPanel({
  messages, loadError, selected, selectedType, setSelectedId, scrollRef, nodeIcon, nodeName, onScroll, controls,
}: {
  messages: Message[]
  loadError: string
  selected?: Message
  selectedType: { label: string; color: string }
  setSelectedId: (id: string) => void
  scrollRef: React.RefObject<HTMLDivElement>
  onScroll: () => void
  controls: React.ReactNode
  nodeIcon: (id: string) => string
  nodeName: (id: string) => string
}) {
  return (
    <div style={feedBodyStyle}>
      {!messages.length && controls}
      {loadError && (
        <p role="status" style={{ fontSize: 12, color: "var(--danger)", padding: '8px 12px', margin: 0, flexShrink: 0 }}>
          {loadError}
        </p>
      )}
      {!loadError && messages.length === 0 && (
        <p style={{ fontSize: 12, color: "var(--muted)", textAlign: 'center', padding: 12, flex: 1 }}>
          暂无活动。
        </p>
      )}
      {selected && messages.length > 0 && (
        <>
          <div ref={scrollRef} onScroll={onScroll} style={listPaneStyle}>
            {controls}
            {messages.map(msg => {
              const t = TYPE_STYLE[msg.type] || TYPE_STYLE.CHAT
              const files = parseFiles(msg.attachments)
              const active = selected.id === msg.id
              return (
                <button
                  key={msg.id}
                  onClick={() => setSelectedId(msg.id)}
                  style={listItemStyle(active, t.color)}
                  type="button"
                >
                  <div style={{ display: 'flex', alignItems: 'center', gap: 5, fontSize: 11, marginBottom: 4 }}>
                    <span>{nodeIcon(msg.fromNodeId)}</span>
                    <span style={routeNameStyle}>{nodeName(msg.fromNodeId)}</span>
                    <span style={{ color: t.color }}>→</span>
                    <span>{nodeIcon(msg.toNodeId)}</span>
                    <span style={routeNameStyle}>{nodeName(msg.toNodeId)}</span>
                    <span style={typeBadgeStyle(t.color)}>{t.label}</span>
                  </div>
                  <div style={summaryStyle}>{msg.summary || summarize(msg.content)}</div>
                  {(msg.round || msg.taskId) && (
                    <div style={metaLineStyle}>
                      {msg.round ? <span>R{msg.round}</span> : null}
                      {msg.taskId ? <span>任务 {msg.taskId.slice(0, 8)}</span> : null}
                    </div>
                  )}
                  {files.length > 0 && (
                    <div style={fileRowStyle}>
                      {files.slice(0, 3).map(f => <span key={f} style={fileChipStyle}>{f}</span>)}
                      {files.length > 3 && <span style={fileChipStyle}>+{files.length - 3}</span>}
                    </div>
                  )}
                  <div style={{ fontSize: 9, color: "var(--muted)", marginTop: 4 }}>
                    {msg.createdAt ? new Date(msg.createdAt).toLocaleTimeString('zh', { hour: '2-digit', minute: '2-digit', second: '2-digit' }) : '时间未记录'}
                  </div>
                </button>
              )
            })}
          </div>

          <div style={detailPaneStyle}>
            <div style={detailHeaderStyle}>
              <div style={{ minWidth: 0 }}>
                <div style={{ display: 'flex', alignItems: 'center', gap: 6, fontSize: 12 }}>
                  <span>{nodeIcon(selected.fromNodeId)}</span>
                  <strong style={{ color: "var(--text)" }}>{nodeName(selected.fromNodeId)}</strong>
                  <span style={{ color: selectedType.color }}>→</span>
                  <span>{nodeIcon(selected.toNodeId)}</span>
                  <strong style={{ color: "var(--text)" }}>{nodeName(selected.toNodeId)}</strong>
                </div>
                <div style={{ fontSize: 10, color: "var(--primary)", marginTop: 3 }}>
                  {new Date(selected.createdAt).toLocaleString('zh')}
                  {selected.round ? ` · R${selected.round}` : ''}
                  {selected.taskId ? ` · task ${selected.taskId.slice(0, 8)}` : ''}
                </div>
              </div>
              <span style={typeBadgeStyle(selectedType.color)}>{selectedType.label}</span>
            </div>

            {(selected.summary || selected.parentMessageId) && (
              <div style={detailMetaStyle}>
                {selected.summary && <span>摘要：{selected.summary}</span>}
                {selected.parentMessageId && <span>承接消息：{selected.parentMessageId.slice(0, 8)}</span>}
              </div>
            )}

            <div style={detailContentStyle}>
              <MarkdownRenderer text={selected.content} />
            </div>

            {parseFiles(selected.attachments).length > 0 && (
              <div style={detailFilesStyle}>
                {parseFiles(selected.attachments).map(f => (
                  <span key={f} style={detailFileChipStyle}>附件: {f}</span>
                ))}
              </div>
            )}
          </div>
        </>
      )}
    </div>
  )
}

function AutoCreatePanel({
  onCanvasGenerated,
  subscribeToTopic,
}: {
  onCanvasGenerated: (result: CanvasGenerationResult) => void
  subscribeToTopic: (topic: string) => () => void
}) {
  const progressSubscription = useRef<(() => void) | null>(null)
  useEffect(() => () => { progressSubscription.current?.(); progressSubscription.current = null }, [])
  const [CREATE_DRAFT_KEY] = useState(() => scopedStorageKey(CREATE_DRAFT_BASE))
  const [CREATE_RESULT_KEY] = useState(() => scopedStorageKey(CREATE_RESULT_BASE))
  // 输入与结果从 localStorage 惰性初始化：本组件在面板收起时会被卸载，靠持久化恢复内容
  const [description, setDescription] = useState(() => {
    try { return localStorage.getItem(CREATE_DRAFT_KEY) || '' } catch { return '' }
  })
  const [files, setFiles] = useState<File[]>([])
  const [creating, setCreating] = useState(false)
  const [error, setError] = useState('')
  const [result, setResult] = useState<CanvasGenerationResult | null>(() => {
    try { return JSON.parse(localStorage.getItem(CREATE_RESULT_KEY) || 'null') } catch { return null }
  })
  const [elapsedMs, setElapsedMs] = useState(0)
  const [progressEvent, setProgressEvent] = useState<CanvasGenerationProgress | null>(null)
  const [requestId, setRequestId] = useState('')
  const startedAt = useRef(0)
  const fileInputRef = useRef<HTMLInputElement>(null)

  // 输入变化即写回本地，确保卸载（收起/切模式）后仍能恢复
  useEffect(() => {
    try { localStorage.setItem(CREATE_DRAFT_KEY, description) } catch { /* 忽略隐私模式等写入失败 */ }
  }, [description])

  // 生成结果持久化；结果被清空时同步删除
  useEffect(() => {
    try {
      if (result) localStorage.setItem(CREATE_RESULT_KEY, JSON.stringify(result))
      else localStorage.removeItem(CREATE_RESULT_KEY)
    } catch { /* 忽略写入失败 */ }
  }, [result])

  useEffect(() => {
    if (!creating) return
    const tick = () => setElapsedMs(Date.now() - startedAt.current)
    tick()
    const interval = window.setInterval(tick, 350)
    return () => window.clearInterval(interval)
  }, [creating])

  useEffect(() => {
    const handler = (event: Event) => {
      const detail = (event as CustomEvent<CanvasGenerationProgress>).detail
      if (!detail || !requestId || detail.requestId !== requestId) return
      setProgressEvent(detail)
    }
    window.addEventListener('coworker-canvas-generation-progress', handler)
    return () => window.removeEventListener('coworker-canvas-generation-progress', handler)
  }, [requestId])

  const { can } = useOrganizationCapabilities()
  const submit = async () => {
    if (!can('board.edit') || !description.trim()) return
    const expectedRevision = boardRevision()
    if (expectedRevision === undefined) { setError('请先加载组织面板后再开始规划'); return }
    const nextRequestId = `canvas-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
    setRequestId(nextRequestId)
    progressSubscription.current?.()
    const unsubscribe = subscribeToTopic(`/topic/canvas/generation/${nextRequestId}`)
    progressSubscription.current = unsubscribe
    startedAt.current = Date.now()
    setElapsedMs(0)
    setProgressEvent({
      requestId: nextRequestId,
      phase: '提交请求',
      detail: '请求已发送，等待后端开始规划',
      progress: 3,
      status: 'RUNNING',
      timestamp: Date.now(),
    })
    setCreating(true)
    setError('')
    setResult(null)
    try {
      const next = await canvasApi.autoCreate(description.trim(), files, nextRequestId, expectedRevision)
      setResult(next)
      onCanvasGenerated(next)
      setProgressEvent({
        requestId: nextRequestId,
        phase: '生成完成',
        detail: next.summary,
        progress: 100,
        status: 'SUCCESS',
        timestamp: Date.now(),
      })
    } catch (e: any) {
      const message = e.response?.data?.error || e.message || '创建失败'
      setError(message)
      setProgressEvent(prev => ({
        requestId: nextRequestId,
        phase: '生成失败',
        detail: message,
        progress: prev?.progress ?? 8,
        status: 'FAILED',
        timestamp: Date.now(),
      }))
    } finally {
      unsubscribe()
      if (progressSubscription.current === unsubscribe) progressSubscription.current = null
      setCreating(false)
    }
  }

  return (
    <div style={creatorBodyStyle}>
      <div style={creatorInputPaneStyle}>
        <textarea
          value={description}
          onChange={e => setDescription(e.target.value)}
          placeholder="例如：为在线教育平台创建公司部门；或：技术部需要添加三个 AI 节点"
          style={creatorTextareaStyle}
          onKeyDown={e => {
            if (e.ctrlKey && e.key === 'Enter') submit()
          }}
        />
        <div style={{ display: 'flex', gap: 8 }}>
          <button type="button" onClick={submit} disabled={!can('board.edit') || creating || !description.trim()} style={creatorPrimaryButtonStyle}>
            {creating ? '生成中...' : '生成画布'}
          </button>
          <button type="button" onClick={() => fileInputRef.current?.click()} disabled={creating} style={creatorAttachButtonStyle}>
            文档
          </button>
          <button type="button" onClick={() => { setDescription(''); setFiles([]) }} disabled={creating} style={creatorSecondaryButtonStyle}>
            清空
          </button>
        </div>
        <input
          ref={fileInputRef}
          type="file"
          multiple
          style={{ display: 'none' }}
          onChange={e => {
            const picked = Array.from(e.target.files || [])
            setFiles(prev => [...prev, ...picked])
            e.currentTarget.value = ''
          }}
        />
        {files.length > 0 && (
          <div style={creatorFileListStyle}>
            {files.map((file, index) => (
              <div key={`${file.name}-${file.size}-${index}`} style={creatorFileItemStyle}>
                <span style={{ flex: 1, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                  {file.name}
                </span>
                <button
                  type="button"
                  disabled={creating}
                  onClick={() => setFiles(prev => prev.filter((_, i) => i !== index))}
                  style={creatorFileRemoveStyle}
                >
                  移除
                </button>
              </div>
            ))}
          </div>
        )}
        {error && <div style={creatorErrorStyle}>{error}</div>}
      </div>

      <div style={creatorResultPaneStyle}>
        {(creating || error) && (
          <GenerationProgress
            elapsedMs={elapsedMs}
            event={progressEvent}
            creating={creating}
            failed={!!error}
          />
        )}

        {result ? (
          <>
            <div style={{ fontSize: 13, fontWeight: 700, color: "var(--text)" }}>{result.summary}</div>
            <GenerationProgress
              elapsedMs={elapsedMs}
              event={progressEvent}
              creating={false}
              failed={false}
              completed
            />
            <div style={creatorStepsStyle}>
              {result.steps.map(step => <span key={step}>{step}</span>)}
            </div>
            <div style={creatorDepartmentsStyle}>
              {result.departments.map(dept => (
                <div key={dept.id} style={creatorDepartmentCardStyle}>
                  <strong>{dept.name}</strong>
                  <span>{dept.nodeIds.length} 个节点</span>
                </div>
              ))}
            </div>
          </>
        ) : (
          <div style={creatorEmptyStyle}>
            <span style={{ fontSize: 13, fontWeight: 700, color: "var(--primary)" }}>组织规划</span>
            <span>常见部门预设已内置；特殊目标会补充专用部门。</span>
          </div>
        )}
      </div>
    </div>
  )
}

function GenerationProgress({
  elapsedMs, event, creating, failed, completed = false,
}: {
  elapsedMs: number
  event: CanvasGenerationProgress | null
  creating: boolean
  failed: boolean
  completed?: boolean
}) {
  const currentIndex = completed
    ? GENERATION_PHASES.length - 1
    : event
      ? Math.max(0, GENERATION_PHASES.findIndex(phase => phase.label === event.phase))
      : 0
  const current = GENERATION_PHASES[currentIndex]
  const progress = completed
    ? 100
    : failed
      ? Math.max(8, Math.round(event?.progress ?? current.progress))
      : Math.min(99, Math.max(3, Math.round(event?.progress ?? current.progress)))
  const seconds = Math.max(0, Math.round(elapsedMs / 1000))
  const phaseLabel = failed ? '生成失败' : completed ? '生成完成' : (event?.phase || current.label)
  const phaseDetail = failed
    ? (event?.detail || '请根据错误信息调整提示词或稍后重试')
    : completed
      ? (event?.detail || '后端步骤已返回，画布已刷新')
      : (event?.detail || current.detail)

  return (
    <div style={generationProgressStyle}>
      <div style={generationProgressHeaderStyle}>
        <div>
          <div style={{ fontSize: 13, fontWeight: 800, color: failed ? "var(--danger)" : "var(--text)" }}>
            {phaseLabel}
          </div>
          <div style={{ fontSize: 11, color: "var(--primary)", marginTop: 2 }}>
            {phaseDetail}
          </div>
        </div>
        <span style={generationTimerStyle}>{seconds}s</span>
      </div>

      <div style={generationBarTrackStyle}>
        <div style={{
          ...generationBarFillStyle,
          width: `${progress}%`,
          background: failed ? "var(--danger)" : completed ? "var(--success)" : "var(--primary)",
        }} />
      </div>

      <div style={generationPhaseListStyle}>
        {GENERATION_PHASES.map((phase, index) => {
          const phaseProgress = event?.progress ?? 0
          const done = completed || index < currentIndex || phase.progress <= phaseProgress - 1
          const active = !completed && !failed && creating && index === currentIndex
          return (
            <div key={phase.label} style={{
              ...generationPhaseItemStyle,
              borderColor: done ? "var(--success-border)" : active ? "var(--primary-border)" : "var(--border)",
              background: done ? "var(--surface)" : active ? "var(--surface)" : "var(--surface)",
            }}>
              <span style={{
                ...generationDotStyle,
                background: done ? "var(--success)" : active ? "var(--primary)" : "var(--page)",
              }} />
              <div style={{ minWidth: 0 }}>
                <div style={{ fontSize: 12, fontWeight: 700, color: "var(--primary)" }}>{phase.label}</div>
                <div style={{ fontSize: 11, color: "var(--primary)", whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                  {phase.detail}
                </div>
              </div>
            </div>
          )
        })}
      </div>
    </div>
  )
}

function PromptOptimizerPanel({ nodes, edges }: { nodes: AINode[]; edges: AIEdge[] }) {
  const defaultInput = `请你作为“总经理”，负责从 0 到 1 推进一个小型项目：

项目方向：个人任务管理小工具的最小可用版本。`
  const [input, setInput] = useState(defaultInput)
  const [copied, setCopied] = useState('')

  const orgPrompt = buildDepartmentPrompt(input, nodes, edges)
  const taskPrompt = buildConversationPrompt(input, nodes, edges)

  const copy = async (label: string, text: string) => {
    await navigator.clipboard.writeText(text)
    setCopied(label)
    window.setTimeout(() => setCopied(''), 1400)
  }

  return (
    <div style={optimizerBodyStyle}>
      <div style={optimizerPaneStyle}>
        <div style={optimizerHeaderStyle}>
          <div>
            <div style={{ fontSize: 13, fontWeight: 700, color: "var(--text)" }}>提示词优化</div>
            <div style={{ fontSize: 11, color: "var(--primary)", marginTop: 2 }}>同时生成组织结构和对话任务提示词</div>
          </div>
        </div>
        <textarea
          value={input}
          onChange={e => setInput(e.target.value)}
          style={optimizerInputStyle}
          placeholder="输入一个简单项目描述..."
        />
        <PromptOutput
          title="创造部门提示词"
          text={orgPrompt}
          copied={copied === 'org'}
          onCopy={() => copy('org', orgPrompt)}
        />
        <PromptOutput
          title="对话任务提示词"
          text={taskPrompt}
          copied={copied === 'task'}
          onCopy={() => copy('task', taskPrompt)}
        />
      </div>
    </div>
  )
}

function PromptOutput({
  title, text, copied, onCopy,
}: {
  title: string
  text: string
  copied: boolean
  onCopy: () => void
}) {
  return (
    <div style={promptOutputStyle}>
      <div style={promptOutputHeaderStyle}>
        <span>{title}</span>
        <button type="button" onClick={onCopy} style={copyButtonStyle}>
          {copied ? '已复制' : '复制'}
        </button>
      </div>
      <textarea readOnly value={text} style={promptOutputTextareaStyle} />
    </div>
  )
}

function buildDepartmentPrompt(input: string, nodes: AINode[], edges: AIEdge[]) {
  const project = extractProjectDirection(input)
  const existing = summarizeCanvas(nodes, edges)
  return `我想做一个偏完整的小型项目，${project}。

要求：
1. 必须只有一个真人节点。
2. 真人节点必须直接连接“总经理”节点。
3. “总经理”必须是整个 AI 组织的唯一入口。
4. 真人节点不能直接连接除总经理以外的任何 AI 节点。
5. 后续所有信息分发、任务拆解、协调、验收都必须由总经理发起。
6. 组织结构中需要包含足够完成一个小项目的角色，例如产品、技术、设计、测试、文档等。
7. 节点数量不要太多，适合验证端到端流程。
8. 请生成清晰的节点职责、上下游连接关系和协作顺序。
9. 结构要能支持：真人给总经理下任务，总经理拆解并依次协调各 AI 节点完成任务。
10. 包含足够精简和必要的部门，每一个部门只能有不超过三个 AI。

当前画布参考：
${existing}

如果当前画布已有节点或部门，请基于当前画布调整；如果已有结构不满足以上要求，请删除或重连为“真人 -> 总经理 -> 各部门/角色”的模式。`
}

function buildConversationPrompt(input: string, nodes: AINode[], edges: AIEdge[]) {
  const project = extractProjectDirection(input)
  const existing = summarizeCanvas(nodes, edges)
  return `请你作为“总经理”，负责从 0 到 1 推进一个小型项目：

项目方向：${project}

当前组织结构：
${existing}

注意：我不会提供完整需求，你需要组织团队自行完成需求探索、市场判断、产品定义、方案设计、技术规划、测试验收和交付总结。

执行要求：
1. 你必须作为唯一入口接收任务，并由你统一拆解、分发、协调和验收。
2. 请先分析当前组织结构，判断哪些部门或角色应该参与这个项目。
3. 执行流程由你自行决定，不需要机械套用固定步骤。
4. 你可以根据项目需要安排市场/用户研究角色先补充目标用户、使用场景、核心痛点和 MVP 边界。
5. 你可以再安排产品角色基于前置输入生成需求清单、用户流程和功能优先级。
6. 你可以安排设计角色输出简洁可用的界面结构或交互建议。
7. 你可以安排技术角色输出实现方案、数据结构、接口或模块拆分。
8. 你可以安排测试角色输出测试要点、验收标准和风险检查。
9. 你可以安排文档角色整理最终说明和交付摘要。
10. 如果你认为某个阶段不需要某个角色，可以说明原因并跳过。
11. 如果某个节点输出不足，你需要继续追问对应节点，而不是直接结束。
12. 所有阶段推进、任务转交、结果汇总都必须由你发起。
13. 真人节点只负责向你下发任务，不参与后续协作。
14. 最终请输出完整交付结果，包括：目标用户、核心需求、MVP 功能范围、设计方案、技术方案、测试验收点、协作过程摘要和最终结论。

请开始组织团队完成这个项目。`
}

function extractProjectDirection(input: string) {
  const compact = input.replace(/\r/g, '').trim()
  const match = compact.match(/项目方向[：:]\s*([^\n]+)/)
  if (match?.[1]) return normalizeProjectText(match[1])
  const lines = compact.split('\n').map(x => x.trim()).filter(Boolean)
  return normalizeProjectText(lines[lines.length - 1] || '一个小型项目')
}

function normalizeProjectText(text: string) {
  const trimmed = text.trim().replace(/[。.;；]+$/, '')
  return trimmed || '一个小型项目'
}

function summarizeCanvas(nodes: AINode[], edges: AIEdge[]) {
  if (nodes.length === 0) return '- 当前画布暂无节点。'

  const humanNodes = nodes.filter(n => n.type === 'HUMAN')
  const aiNodes = nodes.filter(n => n.type === 'AI')
  const manager = aiNodes.find(n => /总经理|CEO|负责人|项目经理/.test(n.name))
  const departments = new Map<string, AINode[]>()
  aiNodes.forEach(node => {
    const dept = node.departmentName || '未分配部门'
    departments.set(dept, [...(departments.get(dept) || []), node])
  })

  const connected = (nodeId: string) => edges
    .filter(e => e.sourceNodeId === nodeId || e.targetNodeId === nodeId)
    .map(e => e.sourceNodeId === nodeId ? e.targetNodeId : e.sourceNodeId)
    .map(id => nodes.find(n => n.id === id))
    .filter(Boolean) as AINode[]

  const lines = [
    `- 真人节点：${humanNodes.length ? humanNodes.map(n => n.name).join('、') : '暂无'}`,
    `- AI 节点数量：${aiNodes.length}`,
    `- 总经理识别：${manager ? manager.name : '未找到名称包含“总经理/CEO/负责人/项目经理”的 AI 节点'}`,
  ]

  if (manager) {
    lines.push(`- 总经理直接连接：${connected(manager.id).map(n => n.name).join('、') || '暂无'}`)
  }

  departments.forEach((members, dept) => {
    lines.push(`- ${dept}：${members.map(n => n.name).join('、')}`)
  })

  return lines.join('\n')
}

function parseFiles(raw?: string): string[] {
  if (!raw) return []
  try {
    const parsed = JSON.parse(raw)
    return Array.isArray(parsed) ? parsed.filter((x): x is string => typeof x === 'string') : []
  } catch {
    return []
  }
}

function summarize(content: string) {
  const compact = content
    .replace(/```[\s\S]*?```/g, '[代码块]')
    .replace(/[#>*_`[\]()]/g, '')
    .replace(/\s+/g, ' ')
    .trim()

  if (!compact) return '（空消息）'

  const sentences = compact
    .split(/(?<=[。！？.!?])\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .join(' ')

  const summary = sentences || compact
  return summary.length > 120 ? summary.slice(0, 120) + '...' : summary
}

const feedBodyStyle: React.CSSProperties = {
  height: 'calc(100% - 48px)',
  minHeight: 0,
  padding: '0 10px 10px',
  display: 'flex',
  flexDirection: 'column',
  gap: 10,
  background: "var(--surface)",
}

const modeSwitchStyle: React.CSSProperties = {
  display: 'flex',
  gap: 2,
  padding: 2,
  border: "1px solid var(--border)",
  borderRadius: 7,
  background: "var(--surface)",
}

function modeButtonStyle(active: boolean): React.CSSProperties {
  return {
    background: active ? "var(--primary)" : 'transparent',
    color: active ? "var(--text)" : "var(--primary)",
    border: 'none',
    borderRadius: 5,
    padding: '3px 8px',
    fontSize: 11,
    fontWeight: 700,
  }
}

const creatorBodyStyle: React.CSSProperties = {
  height: 'calc(100% - 48px)',
  minHeight: 0,
  padding: '0 10px 10px',
  display: 'grid',
  gridTemplateColumns: 'minmax(280px, 420px) 1fr',
  gap: 10,
  background: "var(--surface)",
}

const creatorInputPaneStyle: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 8,
  minWidth: 0,
}

const creatorTextareaStyle: React.CSSProperties = {
  flex: 1,
  minHeight: 180,
  resize: 'none',
  border: "1px solid var(--border)",
  borderRadius: 8,
  padding: 10,
  fontSize: 13,
  lineHeight: 1.6,
  color: "var(--text)",
  background: "var(--surface)",
}

const creatorPrimaryButtonStyle: React.CSSProperties = {
  flex: 1,
  background: "var(--primary)",
  color: "var(--on-accent)",
  borderRadius: 6,
  fontWeight: 700,
}

const creatorSecondaryButtonStyle: React.CSSProperties = {
  width: 82,
  background: "var(--page)",
  color: "var(--primary)",
  borderRadius: 6,
  fontWeight: 700,
}

const creatorAttachButtonStyle: React.CSSProperties = {
  width: 70,
  background: "var(--page)",
  color: "var(--primary)",
  borderRadius: 6,
  fontWeight: 700,
}

const creatorFileListStyle: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 6,
  maxHeight: 92,
  overflow: 'auto',
}

const creatorFileItemStyle: React.CSSProperties = {
  display: 'flex',
  alignItems: 'center',
  gap: 8,
  padding: '6px 8px',
  border: "1px solid var(--border)",
  borderRadius: 6,
  background: "var(--surface)",
  color: "var(--primary)",
  fontSize: 12,
}

const creatorFileRemoveStyle: React.CSSProperties = {
  flexShrink: 0,
  background: "var(--page)",
  color: "var(--primary)",
  fontSize: 11,
  padding: '2px 6px',
  borderRadius: 4,
}

const creatorResultPaneStyle: React.CSSProperties = {
  minWidth: 0,
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 8,
  padding: 12,
  overflow: 'auto',
  display: 'flex',
  flexDirection: 'column',
  gap: 10,
}

const creatorStepsStyle: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 6,
  fontSize: 12,
  lineHeight: 1.5,
  color: "var(--primary)",
}

const generationProgressStyle: React.CSSProperties = {
  border: "1px solid var(--border)",
  borderRadius: 8,
  background: "var(--surface)",
  padding: 10,
  display: 'flex',
  flexDirection: 'column',
  gap: 10,
}

const generationProgressHeaderStyle: React.CSSProperties = {
  display: 'flex',
  alignItems: 'flex-start',
  justifyContent: 'space-between',
  gap: 10,
}

const generationTimerStyle: React.CSSProperties = {
  flexShrink: 0,
  minWidth: 44,
  textAlign: 'center',
  padding: '3px 7px',
  borderRadius: 6,
  border: "1px solid var(--border)",
  background: "var(--surface)",
  color: "var(--primary)",
  fontSize: 11,
  fontWeight: 800,
}

const generationBarTrackStyle: React.CSSProperties = {
  height: 7,
  borderRadius: 999,
  background: "var(--page)",
  overflow: 'hidden',
}

const generationBarFillStyle: React.CSSProperties = {
  height: '100%',
  borderRadius: 999,
  transition: 'width 280ms ease, background 180ms ease',
}

const generationPhaseListStyle: React.CSSProperties = {
  display: 'grid',
  gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))',
  gap: 6,
}

const generationPhaseItemStyle: React.CSSProperties = {
  minWidth: 0,
  display: 'flex',
  alignItems: 'center',
  gap: 7,
  padding: '7px 8px',
  border: "1px solid var(--border)",
  borderRadius: 7,
}

const generationDotStyle: React.CSSProperties = {
  width: 8,
  height: 8,
  borderRadius: 999,
  flexShrink: 0,
}

const creatorDepartmentsStyle: React.CSSProperties = {
  display: 'grid',
  gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))',
  gap: 8,
}

const creatorDepartmentCardStyle: React.CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 4,
  padding: 10,
  border: "1px solid var(--border)",
  borderRadius: 8,
  background: "var(--surface)",
  fontSize: 12,
  color: "var(--primary)",
}

const creatorEmptyStyle: React.CSSProperties = {
  height: '100%',
  display: 'flex',
  flexDirection: 'column',
  justifyContent: 'center',
  gap: 6,
  textAlign: 'center',
  color: "var(--primary)",
  fontSize: 12,
}

const creatorErrorStyle: React.CSSProperties = {
  padding: '8px 10px',
  border: "1px solid var(--border)",
  borderRadius: 6,
  background: "var(--surface)",
  color: "var(--danger)",
  fontSize: 12,
}

const optimizerBodyStyle: React.CSSProperties = {
  height: 'calc(100% - 48px)',
  minHeight: 0,
  padding: '0 10px 10px',
  background: "var(--surface)",
}

const optimizerPaneStyle: React.CSSProperties = {
  height: '100%',
  minWidth: 0,
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 8,
  padding: 10,
  overflow: 'auto',
  display: 'flex',
  flexDirection: 'column',
  gap: 8,
}

const optimizerHeaderStyle: React.CSSProperties = {
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'space-between',
  gap: 8,
}

const optimizerInputStyle: React.CSSProperties = {
  height: 74,
  minHeight: 74,
  resize: 'vertical',
  border: "1px solid var(--border)",
  borderRadius: 7,
  padding: 8,
  fontSize: 12,
  lineHeight: 1.5,
  color: "var(--text)",
  background: "var(--surface)",
}

const promptOutputStyle: React.CSSProperties = {
  minHeight: 0,
  display: 'flex',
  flexDirection: 'column',
  gap: 6,
}

const promptOutputHeaderStyle: React.CSSProperties = {
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'space-between',
  gap: 8,
  fontSize: 12,
  fontWeight: 700,
  color: "var(--primary)",
}

const promptOutputTextareaStyle: React.CSSProperties = {
  height: 132,
  minHeight: 110,
  resize: 'vertical',
  border: "1px solid var(--border)",
  borderRadius: 7,
  padding: 8,
  fontSize: 11,
  lineHeight: 1.5,
  color: "var(--primary)",
  background: "var(--surface)",
  whiteSpace: 'pre-wrap',
}

const copyButtonStyle: React.CSSProperties = {
  width: 58,
  padding: '3px 7px',
  border: "1px solid var(--primary-border)",
  borderRadius: 6,
  background: "var(--surface)",
  color: "var(--primary)",
  fontSize: 11,
  fontWeight: 700,
}

const listPaneStyle: React.CSSProperties = {
  width: '100%',
  minWidth: 0,
  maxWidth: 'none',
  maxHeight: 230,
  overflowY: 'auto',
  display: 'flex',
  flexDirection: 'column',
  gap: 6,
  paddingRight: 2,
  background: "var(--surface)",
}

const detailPaneStyle: React.CSSProperties = {
  flex: 1,
  minWidth: 0,
  display: 'flex',
  flexDirection: 'column',
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 8,
  overflow: 'hidden',
}

const detailHeaderStyle: React.CSSProperties = {
  display: 'flex',
  alignItems: 'flex-start',
  justifyContent: 'space-between',
  gap: 10,
  padding: '10px 12px',
  borderBottom: "1px solid var(--border)",
  background: "var(--surface)",
}

const detailContentStyle: React.CSSProperties = {
  flex: 1,
  minHeight: 0,
  overflow: 'auto',
  padding: 12,
}

const detailFilesStyle: React.CSSProperties = {
  display: 'flex',
  gap: 6,
  flexWrap: 'wrap',
  padding: '8px 12px',
  borderTop: "1px solid var(--border)",
  background: "var(--surface)",
}

function listItemStyle(active: boolean, color: string): React.CSSProperties {
  return {
    width: '100%',
    textAlign: 'left',
    background: active ? "var(--page)" : "var(--surface)",
    border: `1px solid ${active ? color : "var(--border)"}`,
    borderRadius: 8,
    padding: '8px 10px',
    cursor: 'pointer',
  }
}

const routeNameStyle: React.CSSProperties = {
  color: "var(--text)",
  fontWeight: 600,
  overflow: 'hidden',
  textOverflow: 'ellipsis',
  whiteSpace: 'nowrap',
}

const summaryStyle: React.CSSProperties = {
  fontSize: 12,
  color: "var(--primary)",
  lineHeight: 1.45,
  display: '-webkit-box',
  WebkitLineClamp: 2,
  WebkitBoxOrient: 'vertical',
  overflow: 'hidden',
}

const metaLineStyle: React.CSSProperties = {
  display: 'flex',
  gap: 6,
  marginTop: 5,
  fontSize: 10,
  color: "var(--primary)",
}

const detailMetaStyle: React.CSSProperties = {
  display: 'flex',
  flexWrap: 'wrap',
  gap: 8,
  padding: '7px 12px',
  fontSize: 11,
  color: "var(--primary)",
  borderBottom: "1px solid var(--border)",
  background: "var(--surface)",
}

const fileRowStyle: React.CSSProperties = {
  marginTop: 5,
  display: 'flex',
  flexWrap: 'wrap',
  gap: 4,
}

const fileChipStyle: React.CSSProperties = {
  maxWidth: 150,
  overflow: 'hidden',
  textOverflow: 'ellipsis',
  whiteSpace: 'nowrap',
  fontSize: 10,
  color: "var(--primary)",
  background: "var(--surface)",
  borderRadius: 4,
  padding: '1px 6px',
}

const detailFileChipStyle: React.CSSProperties = {
  fontSize: 11,
  color: "var(--primary)",
  background: "var(--surface)",
  border: "1px solid var(--border)",
  borderRadius: 4,
  padding: '3px 8px',
}

function typeBadgeStyle(color: string): React.CSSProperties {
  return {
    flexShrink: 0,
    marginLeft: 'auto',
    fontSize: 9,
    padding: '2px 7px',
    borderRadius: 8,
    background: color + '22',
    color,
  }
}
