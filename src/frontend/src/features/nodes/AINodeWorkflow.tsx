import TaskInstructions from '../tasks/TaskInstructions'
import { useOrganizationCapabilities } from '../../shared/auth/OrganizationCapabilitiesContext'
import { getRequestScope } from '../../shared/api/scope'
import { runtimeApi } from '../../shared/api/client'
import { useMemo, useState } from 'react'
import type { CSSProperties } from 'react'
import type { AINode, NodeWorkflow, TaskWorkflowAssignment } from '../../shared/types'

interface Props {
  node: AINode
  nodes: AINode[]
  workflow: NodeWorkflow | null
  error: string
  loading: boolean
}

const TERMINAL = new Set(['DONE', 'FAILED', 'CANCELLED', 'COMPLETED', 'REJECTED', 'SUPERSEDED'])

export default function AINodeWorkflow({ node, nodes, workflow, error, loading }: Props) {
  const { can } = useOrganizationCapabilities()
  const accountId = getRequestScope().accountId
  const ownsNode = (id?: string) => !!id && nodes.some(item => item.id === id && item.ownerAccountId === accountId)
  const [stopped, setStopped] = useState<Set<string>>(new Set())
  const [stopping, setStopping] = useState<string | null>(null)
  const [confirmStop, setConfirmStop] = useState<string | null>(null)
  const [stopError, setStopError] = useState('')
  const nodeMap = useMemo(() => new Map(nodes.map(item => [item.id, item])), [nodes])
  const tasks = workflow?.tasks || []
  const activeCount = tasks.filter(task => !TERMINAL.has(task.status) && !stopped.has(task.id)).length

  return (
    <section className="ai-panel-view ai-workflow-view" aria-label={`${node.name} 的任务工作流`}>
      <header className="ai-panel-view-header">
        <div>
          <span>LIVE TASK FLOW</span>
          <h3>任务工作流</h3>
          <p>展示任务分发、执行节点与当前状态</p>
        </div>
        <strong>{activeCount}</strong>
      </header>

      <div className="ai-workflow-list">
        {stopError && <div className="ai-panel-empty is-error" role="alert">{stopError}</div>}
        {error && <div className="ai-panel-empty is-error">{error}</div>}
        {!error && loading && tasks.length === 0 && <div className="ai-panel-empty">正在加载任务工作流...</div>}
        {!error && !loading && tasks.length === 0 && <div className="ai-panel-empty">当前节点暂无相关任务</div>}
        {tasks.map(task => {
          const assignments = flattenAssignments(task.assignments)
          const currentNode = task.currentNodeId ? nodeMap.get(task.currentNodeId) : undefined
          return (
            <article key={task.id} className="ai-workflow-task">
              <header>
                <div>
                  <span className="ai-workflow-task-id">TASK {task.id.slice(0, 8)}</span>
                  <h4>{task.title}</h4>
                </div>
                <span className="ai-workflow-status" data-status={task.status}>{stopped.has(task.id) ? '已停止' : statusLabel(task.status)}</span>
                {(can('task.stop.any') || (can('task.stop.own') && (ownsNode(task.originNodeId) || ownsNode(task.currentNodeId)))) && !TERMINAL.has(task.status) && !stopped.has(task.id) && <button disabled={stopping === task.id} onClick={async () => { if(confirmStop !== task.id) { setConfirmStop(task.id); return } setStopping(task.id); setStopError(''); try { await runtimeApi.stopTask(task.id); setStopped(previous => new Set([...previous, task.id])) } catch (exception: any) { setStopError(exception.response?.data?.error || '停止任务失败') } finally { setStopping(null) } }}>{stopping === task.id ? '停止中…' : confirmStop === task.id ? '确认停止' : '停止任务'}</button>}
              </header>
              {confirmStop === task.id && !stopped.has(task.id) && <div role="status">停止后不能继续执行此任务。<button onClick={() => setConfirmStop(null)}>暂不停止</button></div>}
              <TaskInstructions taskId={task.id} revision={task.instructionRevision} contractJson={task.contractJson}
                editable={can('task.run') && (can('task.stop.any') || ownsNode(task.originNodeId)) && !TERMINAL.has(task.status) && !stopped.has(task.id)} />
              <div className="ai-workflow-meta">
                <span>当前节点：{currentNode?.name || '等待调度'}</span>
                <span>轮次 R{task.roundCount}</span>
                <time>{formatTime(task.updatedAt)}</time>
              </div>

              <div className="ai-workflow-meta" role="status">
                <span>{task.status === 'FAILED' ? '自动尝试已结束。请核对下方原因和已生成文件，再从发起节点明确重新创建任务。' : task.status === 'CANCELLED' || stopped.has(task.id) ? '已停止；迟到结果不能继续操作。' : task.attempts?.some(a => a.instruction_revision === task.instructionRevision && a.kind === 'MODEL' && a.status === 'RUNNING') ? '正在等待模型提供方响应；可停止任务。' : task.status === 'WAITING_HUMAN' || task.status === 'REVIEWING' ? '等待人工处理，请查看对应请求或审批。' : '按当前任务要求推进。'}</span>
                <span>本次未自动采用未经确认的历史记忆。</span>
                {task.lastError && <span role="alert">{task.lastError}</span>}
                {!!task.attempts?.length && <details><summary>查看尝试记录（模型耗时单独统计）</summary>
                  {task.attempts.filter(a => a.instruction_revision === task.instructionRevision).map(a => <div key={a.id}>
                    {a.kind === 'MODEL' ? '模型请求' : '运行尝试'} · {({RUNNING:'进行中',SUCCEEDED:'成功',FAILED:'失败',UNKNOWN:'结果待核对',CANCELLED:'已停止',SUPERSEDED:'要求已修订'} as Record<string,string>)[a.status] || a.status} · {formatTime(a.started_at)}
                    {a.kind === 'MODEL' && a.status !== 'RUNNING' && ` · 提供方${a.status === 'UNKNOWN' ? '预留上限' : '耗时'} ${(a.provider_ms / 1000).toFixed(1)} 秒`}{a.error_code && ` · ${a.error_code}`}
                  </div>)}
                </details>}
              </div>

              <div className="ai-workflow-assignments">
                {assignments.length === 0 && <div className="ai-workflow-empty-row">尚未创建子任务</div>}
                {assignments.map(({ assignment, depth }) => {
                  const assignee = nodeMap.get(assignment.assigneeNodeId)
                  return (
                    <div
                      key={assignment.id}
                      className="ai-workflow-assignment"
                      style={{ '--workflow-depth': depth } as CSSProperties}
                    >
                      <span className="ai-workflow-rail" aria-hidden="true" />
                      <span className="ai-workflow-node-state" data-active={assignee?.status === 'PROCESSING'} />
                      <div className="ai-workflow-assignment-copy">
                        <div>
                          <strong>{assignment.assignerName}</strong>
                          <span>→</span>
                          <strong>{assignment.assigneeName}</strong>
                          <em data-status={assignment.status}>{statusLabel(assignment.status)}</em>
                        </div>
                        <p title={assignment.objective}>{assignment.objective}</p>
                      </div>
                      <time>{formatTime(assignment.updatedAt)}</time>
                    </div>
                  )
                })}
              </div>
            </article>
          )
        })}
      </div>
    </section>
  )
}

function flattenAssignments(assignments: TaskWorkflowAssignment[]) {
  const byParent = new Map<string, TaskWorkflowAssignment[]>()
  const ids = new Set(assignments.map(item => item.id))
  assignments.forEach(item => {
    const parent = item.parentAssignmentId && ids.has(item.parentAssignmentId) ? item.parentAssignmentId : 'root'
    byParent.set(parent, [...(byParent.get(parent) || []), item])
  })
  const result: Array<{ assignment: TaskWorkflowAssignment; depth: number }> = []
  const append = (parent: string, depth: number) => {
    ;(byParent.get(parent) || []).forEach(item => {
      result.push({ assignment: item, depth })
      append(item.id, depth + 1)
    })
  }
  append('root', 0)
  return result
}

function statusLabel(status: string) {
  return ({
    CREATED: '已创建', IN_PROGRESS: '执行中', RUNNING: '执行中', WAITING_NODE: '等待节点', WAITING_DEPENDENCY: '等待下游',
    WAITING_HUMAN: '等待人工', REVIEWING: '待审核', PENDING: '待执行', SUBMITTED: '待验收',
    COMPLETED: '已完成', DONE: '已完成', FAILED: '失败', CANCELLED: '已停止', REJECTED: '已驳回',
    SUPERSEDED: '旧要求已失效', REWORK: '待返工', AT_RISK: '有风险', BLOCKED: '已阻塞',
  } as Record<string, string>)[status] || status
}

function formatTime(value?: string) {
  if (!value) return ''
  return new Date(value).toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}
