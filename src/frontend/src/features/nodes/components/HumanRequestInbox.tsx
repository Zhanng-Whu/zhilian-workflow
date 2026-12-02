import { useOrganizationCapabilities } from '../../../shared/auth/OrganizationCapabilitiesContext'
import { getRequestScope } from '../../../shared/api/scope'
import React, { useState } from 'react'
import type { HumanRequest } from '../../../shared/types'
import { humanRequestApi } from '../../../shared/api/client'

interface Props {
  humanNodeId: string
  requests: HumanRequest[]
  onResponded: () => void
}

interface Draft {
  content: string
  credentialRef: string
  decision: 'APPROVED' | 'REJECTED'
  files: File[]
}

const emptyDraft = (): Draft => ({
  content: '',
  credentialRef: '',
  decision: 'APPROVED',
  files: [],
})

const typeLabels: Record<HumanRequest['type'], string> = {
  DATA_INPUT: '补充数据',
  FILE_INPUT: '提供文件',
  CREDENTIAL_SETUP: '配置账户',
  HUMAN_ACTION: '人工操作',
  PERMISSION: '操作授权',
  DECISION: '业务决策',
}

export default function HumanRequestInbox({ humanNodeId, requests, onResponded }: Props) {
  const { can } = useOrganizationCapabilities()
  const [drafts, setDrafts] = useState<Record<string, Draft>>({})
  const [submittingId, setSubmittingId] = useState<string | null>(null)
  const [errors, setErrors] = useState<Record<string, string>>({})

  const draftFor = (id: string) => drafts[id] || emptyDraft()
  const updateDraft = (id: string, patch: Partial<Draft>) => {
    setDrafts(current => ({ ...current, [id]: { ...(current[id] || emptyDraft()), ...patch } }))
  }

  const submit = async (request: HumanRequest) => {
    if (!can('task.run') || request.assigneeAccountId !== getRequestScope().accountId) return
    const draft = draftFor(request.id)
    const content = request.type === 'PERMISSION'
      ? `${draft.decision}${draft.content.trim() ? `: ${draft.content.trim()}` : ''}`
      : draft.content.trim()
    setSubmittingId(request.id)
    setErrors(current => ({ ...current, [request.id]: '' }))
    try {
      await humanRequestApi.respond(request.id, humanNodeId, {
        content,
        credentialRef: draft.credentialRef.trim(),
        files: draft.files,
      })
      setDrafts(current => {
        const next = { ...current }
        delete next[request.id]
        return next
      })
      onResponded()
    } catch (error: any) {
      setErrors(current => ({
        ...current,
        [request.id]: error.response?.data?.error || error.message || '提交失败',
      }))
    } finally {
      setSubmittingId(null)
    }
  }

  if (requests.length === 0) {
    return (
      <section className="human-request-inbox" style={paneStyle}>
        <div style={headerStyle}>
          <div>
            <h3 style={titleStyle}>待处理请求</h3>
            <p style={subtleStyle}>AI 缺少资料、文件、账户能力或人工操作时会在这里等待。</p>
          </div>
          <span style={countStyle}>0</span>
        </div>
        <p style={{ ...subtleStyle, marginTop: 18 }}>当前没有需要处理的请求</p>
      </section>
    )
  }

  return (
    <section className="human-request-inbox" style={paneStyle}>
      <div style={headerStyle}>
        <div>
          <h3 style={titleStyle}>待处理请求</h3>
          <p style={subtleStyle}>提交后只恢复对应 Task，不会创建新任务。</p>
        </div>
        <span style={countStyle}>{requests.length}</span>
      </div>

      <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
        {requests.map(request => {
          const draft = draftFor(request.id)
          const required = requiredInputs(request)
          const needsFiles = request.type === 'FILE_INPUT'
          const needsCredentialRef = request.type === 'CREDENTIAL_SETUP'
          const mine = request.assigneeAccountId === getRequestScope().accountId
          const disabled = submittingId === request.id || !mine || !can('task.run')
          return (
            <article key={request.id} className="human-request-card" style={requestStyle}>
              <div style={requestHeaderStyle}>
                <div style={{ minWidth: 0 }}>
                  <span className="human-request-type" style={typeStyle}>{typeLabels[request.type]}</span>
                  <h4 style={requestTitleStyle}>{request.title}</h4>
                </div>
                <code className="human-request-task" style={taskStyle}>Task {request.taskId.slice(0, 8)}</code>
              </div>

              <p style={descriptionStyle}>{request.description}</p>
              {required.length > 0 && (
                <div className="human-request-required" style={requiredStyle}>
                  <strong>需要提供</strong>
                  <ul style={{ margin: '6px 0 0', paddingLeft: 18 }}>
                    {required.map(item => <li key={item}>{item}</li>)}
                  </ul>
                </div>
              )}

              {request.type === 'PERMISSION' && (
                <div className="human-request-field" style={fieldStyle}>
                  <label style={labelStyle}>决定</label>
                  <select
                    value={draft.decision}
                    onChange={event => updateDraft(request.id, {
                      decision: event.target.value as Draft['decision'],
                    })}
                  >
                    <option value="APPROVED">批准</option>
                    <option value="REJECTED">拒绝</option>
                  </select>
                </div>
              )}

              {!needsCredentialRef && (
                <div className="human-request-field" style={fieldStyle}>
                  <label style={labelStyle}>
                    {needsFiles ? '补充说明（可选）' : request.type === 'PERMISSION' ? '决定说明（可选）' : '响应内容'}
                  </label>
                  <textarea
                    rows={4}
                    value={draft.content}
                    onChange={event => updateDraft(request.id, { content: event.target.value })}
                    placeholder={request.type === 'HUMAN_ACTION' ? '说明已完成的动作及可核对结果' : '填写 AI 继续任务所需的信息'}
                  />
                </div>
              )}

              {needsCredentialRef && (
                <div className="human-request-field" style={fieldStyle}>
                  <label style={labelStyle}>安全配置引用</label>
                  <input
                    value={draft.credentialRef}
                    onChange={event => updateDraft(request.id, { credentialRef: event.target.value })}
                    placeholder="例如 nacos://COWOKER/provider-account"
                    autoComplete="off"
                  />
                  <p style={warningStyle}>这里只填写配置名称或引用，不要输入 API Key、Token 或密码。</p>
                </div>
              )}

              {(needsFiles || request.type === 'HUMAN_ACTION') && (
                <div className="human-request-field" style={fieldStyle}>
                  <label style={labelStyle}>{needsFiles ? '文件' : '完成证明（可选）'}</label>
                  <input
                    type="file"
                    multiple
                    accept={needsFiles ? undefined : 'image/*,.pdf,.txt,.md'}
                    onChange={event => updateDraft(request.id, {
                      files: Array.from(event.target.files || []),
                    })}
                  />
                  {draft.files.length > 0 && (
                    <p style={subtleStyle}>{draft.files.map(file => file.name).join('、')}</p>
                  )}
                </div>
              )}

              {request.resumeInstruction && (
                <p className="human-request-resume" style={resumeStyle}>恢复位置：{request.resumeInstruction}</p>
              )}
              {errors[request.id] && <p style={errorStyle}>{errors[request.id]}</p>}

              <button
                type="button"
                disabled={disabled}
                onClick={() => submit(request)}
                style={submitStyle}
              >
                {!can('task.run') ? '当前没有执行权限' : !mine ? '由指定责任人处理' : disabled ? '提交中...' : '提交并恢复任务'}
              </button>
            </article>
          )
        })}
      </div>
    </section>
  )
}

function requiredInputs(request: HumanRequest): string[] {
  if (!request.responseSchemaJson) return []
  try {
    const value = JSON.parse(request.responseSchemaJson)
    return Array.isArray(value.requiredInputs)
      ? value.requiredInputs.filter((item: unknown): item is string => typeof item === 'string')
      : []
  } catch {
    return []
  }
}

const paneStyle: React.CSSProperties = {
  flex: 1,
  minWidth: 0,
  minHeight: 0,
  overflowY: 'auto',
  padding: 18,
  background: "var(--surface)",
}
const headerStyle: React.CSSProperties = {
  display: 'flex',
  justifyContent: 'space-between',
  gap: 12,
  paddingBottom: 12,
  marginBottom: 14,
  borderBottom: "1px solid var(--border)",
}
const titleStyle: React.CSSProperties = { margin: 0, fontSize: 14, color: "var(--text)" }
const subtleStyle: React.CSSProperties = { margin: '4px 0 0', color: "var(--muted)", fontSize: 11, lineHeight: 1.5 }
const countStyle: React.CSSProperties = {
  minWidth: 28, height: 28, display: 'grid', placeItems: 'center', borderRadius: 6,
  border: "1px solid var(--border)", color: "var(--text)", fontSize: 11, fontWeight: 700,
}
const requestStyle: React.CSSProperties = {
  border: "1px solid var(--border)", borderRadius: 7, padding: 14, background: "var(--raised)",
  boxShadow: '0 10px 24px rgba(0,0,0,0.18)',
}
const requestHeaderStyle: React.CSSProperties = {
  display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 10,
}
const typeStyle: React.CSSProperties = { color: "var(--primary)", fontSize: 10, fontWeight: 700 }
const requestTitleStyle: React.CSSProperties = { margin: '3px 0 0', fontSize: 14, color: "var(--text)", lineHeight: 1.35 }
const taskStyle: React.CSSProperties = { flexShrink: 0, color: "var(--muted)", fontSize: 10 }
const descriptionStyle: React.CSSProperties = { color: "var(--text)", fontSize: 12, lineHeight: 1.6, whiteSpace: 'pre-wrap' }
const requiredStyle: React.CSSProperties = {
  padding: '9px 10px', marginBottom: 12, borderLeft: "3px solid var(--primary-border)",
  background: "var(--surface)", color: "var(--text)", fontSize: 11, lineHeight: 1.5,
}
const fieldStyle: React.CSSProperties = { display: 'flex', flexDirection: 'column', gap: 6, marginTop: 10 }
const labelStyle: React.CSSProperties = { color: "var(--text)", fontSize: 11, fontWeight: 700 }
const warningStyle: React.CSSProperties = { margin: 0, color: "var(--warning)", fontSize: 10, lineHeight: 1.45 }
const resumeStyle: React.CSSProperties = { margin: '12px 0 0', color: "var(--muted)", fontSize: 10, lineHeight: 1.5 }
const errorStyle: React.CSSProperties = { margin: '10px 0 0', color: "var(--danger)", fontSize: 11 }
const submitStyle: React.CSSProperties = {
  width: '100%', marginTop: 12, border: "1px solid var(--border)", borderRadius: 6, padding: '9px 12px',
  background: "var(--inset)", color: "var(--text)", fontSize: 12, fontWeight: 700,
}
