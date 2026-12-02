import { useEffect, useState } from 'react'
import { nodeApi } from '../../shared/api/client'
import MarkdownRenderer from '../../shared/ui/MarkdownRenderer'

interface RecordedContext {
  source: string; available: boolean; nodeId: string; snapshotId?: string; runId?: string;
  taskId?: string; createdAt?: string; recordedContent?: string; messageCount?: number;
}

export default function ContextViewer({ nodeId }: { nodeId: string }) {
  const [data,setData] = useState<RecordedContext | null>(null)
  const [runs,setRuns] = useState<Array<{id:string;roundNumber:number;startedAt:string}>>([])
  const [runId,setRunId] = useState('')
  const [refresh,setRefresh] = useState(0)
  const [error,setError] = useState<string | null>(null)
  const [loading,setLoading] = useState(false)
  useEffect(() => { setRunId(''); setData(null); setRuns([]) },[nodeId])
  useEffect(() => {
    let active=true, pending=false
    const load=async () => {
      if (pending) return
      pending=true;setLoading(true)
      try {
        const [context,memory]=await Promise.all([nodeApi.getContext(nodeId,runId || undefined),nodeApi.getMemory(nodeId)])
        if (active) { setData(context);setRuns(memory.recentRuns || []);setError(null) }
      } catch(e:any) {
        if (active) { setData(null);setError(e.response?.data?.error || '运行快照暂不可读，请重试') }
      } finally { pending=false;if(active)setLoading(false) }
    }
    void load()
    const timer=setInterval(() => { if(document.visibilityState==='visible')void load() },5000)
    return () => { active=false;clearInterval(timer) }
  },[nodeId,runId,refresh])
  const current=data?.nodeId===nodeId ? data : null
  return <section style={{display:'flex',flexDirection:'column',gap:12,color:'var(--text)'}}>
    <div style={{display:'flex',gap:8,alignItems:'center',flexWrap:'wrap'}}>
      <strong>实际运行快照</strong>
      <select aria-label="选择运行记录" value={runId} onChange={e=>{setRunId(e.target.value);setData(null)}} style={{maxWidth:'100%'}}>
        <option value="">最近一次有快照的运行</option>
        {runs.map(run=><option key={run.id} value={run.id}>第 {run.roundNumber} 轮 · {new Date(run.startedAt).toLocaleString('zh-CN')}</option>)}
      </select>
      <button onClick={()=>setRefresh(n=>n+1)} disabled={loading}>{loading?'读取中…':'刷新快照'}</button>
    </div>
    <p style={{margin:0,fontSize:12,color:'var(--muted)'}}>展示运行开始时保存的上下文；刷新只读取记录，不调用模型或重建文件。后续工具交互不包含在此起始快照中。</p>
    {error && <p role="alert" style={{color:'var(--danger)'}}>{error}</p>}
    {current?.available ? <>
      <div style={{fontSize:12,color:'var(--muted)'}}>记录时间：{new Date(current.createdAt!).toLocaleString('zh-CN')} · {current.messageCount} 条消息</div>
      <details><summary>记录标识</summary><p>运行：{current.runId}<br/>快照：{current.snapshotId}<br/>任务：{current.taskId || '无关联任务'}</p></details>
      <div style={{background:'var(--surface)',border:'1px solid var(--border)',borderRadius:8,padding:12,maxHeight:680,overflow:'auto'}}><MarkdownRenderer text={current.recordedContent || '（空快照）'} /></div>
    </> : !loading && !error && <p>暂无已保存的运行快照。节点执行后会在这里显示真实记录。</p>}
  </section>
}
