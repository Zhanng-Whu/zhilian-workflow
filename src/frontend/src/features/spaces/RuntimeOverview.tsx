import { useCallback, useEffect, useState } from 'react'
import { useOrganizationCapabilities } from '../../shared/auth/OrganizationCapabilitiesContext'
import { api, nodeApi, runtimeApi } from '../../shared/api/client'
import type { AINode, NodeWorkflow } from '../../shared/types'
import AINodeWorkflow from '../nodes/AINodeWorkflow'

export default function RuntimeOverview({ nodes }: { nodes: AINode[] }) {
  const { can } = useOrganizationCapabilities()
  const [stoppingAll, setStoppingAll] = useState(false)
  const [usage, setUsage] = useState<Awaited<ReturnType<typeof runtimeApi.usage>> | null>(null)
  const [workflows, setWorkflows] = useState<Record<string, NodeWorkflow>>({})
  const [error, setError] = useState(''); const [loading, setLoading] = useState(true)
  const nodeIds = nodes.filter(node => node.type === 'AI').map(node => node.id).join(',')
  const load = useCallback(async () => {
    try {
      const [nextUsage, rows] = await Promise.all([runtimeApi.usage(), Promise.all(nodeIds.split(',').filter(Boolean).map(async id => [id, await nodeApi.getWorkflow(id)] as const))])
      setUsage(nextUsage); setWorkflows(Object.fromEntries(rows)); setError('')
    } catch (exception: any) { if (exception.code !== 'ERR_CANCELED') setError(exception.response?.data?.error || '任务和资源信息加载失败') }
    finally { setLoading(false) }
  }, [nodeIds])
  useEffect(() => { void load(); const timer = setInterval(load, 5000); return () => clearInterval(timer) }, [load])
  const tokens = usage?.model.reduce((sum, row) => sum + Number(row.completed_model_tokens || 0), 0) || 0
  const reserved = usage?.model.reduce((sum, row) => sum + Number(row.reserved_model_tokens || 0), 0) || 0
  return <div className="runtime-overview"><header><h2>目标与任务</h2><p>查看当前组织的执行任务、用量和停止入口。</p><button onClick={load}>刷新</button>{can('task.stop.any') && <button disabled={stoppingAll} onClick={async () => { if (!confirm('停止当前组织的全部进行中任务？')) return; setStoppingAll(true); try { await api.post('/runtime/tasks/stop-all'); await load() } catch (exception: any) { setError(exception.response?.data?.error || '停止任务失败') } finally { setStoppingAll(false) } }}>{stoppingAll ? '正在停止…' : '停止组织全部任务'}</button>}</header>{error && <p className="space-error" role="alert">{error}</p>}<div className="runtime-usage"><article><strong>{usage ? `${(usage.storageBytes / 1024 / 1024).toFixed(1)} MB` : '—'}</strong><span>文件存储</span></article><article><strong>{tokens.toLocaleString()}</strong><span>已记录模型 Token</span></article><article><strong>{reserved.toLocaleString()}</strong><span>已预留模型 Token</span></article></div>{nodes.filter(node => node.type === 'AI').map(node => <AINodeWorkflow key={node.id} node={node} nodes={nodes} workflow={workflows[node.id] || null} loading={loading} error="" />)}{!nodes.some(node => node.type === 'AI') && <p>暂无 AI 节点，请先创建节点并分配任务。</p>}</div>
}
