import React, { useState, useEffect, useCallback, useRef } from 'react'
import Sidebar from '../features/sidebar/Sidebar'
import { nodeApi, edgeApi } from '../shared/api/client'
import { useWebSocket } from '../shared/hooks/useWebSocket'
import { getRequestScope } from '../shared/api/scope'
import { createSnapshotRefresh } from '../shared/lib/snapshotRefresh'
import type { AINode, AIEdge, SelectedEntity, CanvasGenerationResult, Account, NodeType } from '../shared/types'
import { recordEdgeActivity } from '../features/canvas/edgeActivity'
import type { ActiveEdgeState } from '../features/canvas/canvasTypes'
import { nodeIdentity } from '../shared/ui/nodeIdentity'
import { boardApi, BOARD_REFRESH_EVENT } from '../features/canvas/boardApi'
import type { BoardSnapshot, BoardLayout, NodePositions } from '../features/canvas/boardTypes'
import { OrganizationCapabilitiesProvider } from '../shared/auth/OrganizationCapabilitiesContext'
import { deferredFeature } from '../shared/ui/deferredFeature'
import type { WorkspaceEntry } from '../features/spaces/workspaceEntry'

const Canvas = deferredFeature(() => import('../features/canvas/Canvas'))
const ActivityFeed = deferredFeature(() => import('../features/activity/ActivityFeed'))
const ConversationHistory = deferredFeature(() => import('../features/chat/ConversationHistory'))
const RuntimeOverview = deferredFeature(() => import('../features/spaces/RuntimeOverview'))

export default function BusinessWorkspace({ currentAccount, header, entry }: { currentAccount: Account; header: React.ReactNode; entry?: WorkspaceEntry }) {
  const [nodes, setNodes] = useState<AINode[]>([])
  const [edges, setEdges] = useState<AIEdge[]>([])
  const [selected, setSelected] = useState<SelectedEntity>(entry ? { type: 'node', id: entry.nodeId } : null)
  const [board, setBoard] = useState<BoardSnapshot | null>(null)
  const latestBoard = useRef<BoardSnapshot | null>(null)
  const boardRefresh = useRef<ReturnType<typeof createSnapshotRefresh<BoardSnapshot>>>()
  const canEdit = !!board?.capabilities.includes('board.edit')
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState('')
  const [toast, setToast] = useState<string | null>(null)
  const [createNodeOpen, setCreateNodeOpen] = useState(false)
  const [newNodeName, setNewNodeName] = useState('')
  const [newNodeType, setNewNodeType] = useState<NodeType>('AI')
  const [creatingNode, setCreatingNode] = useState(false)
  const [workspaceView, setWorkspaceView] = useState<'canvas' | 'activity' | 'history' | 'create' | 'optimize' | 'goals'>('canvas')
  const toastTimer = useRef<ReturnType<typeof setTimeout>>()
  const entryChecked = useRef(false)

  // Briefly show delivered messages; this does not imply that an AI is still executing.
  const [activeEdges, setActiveEdges] = useState<Record<string, ActiveEdgeState>>({})

  const showToast = useCallback((msg: string) => {
    clearTimeout(toastTimer.current)
    setToast(null)
    requestAnimationFrame(() => {
      setToast(msg)
      toastTimer.current = setTimeout(() => setToast(null), 2000)
    })
  }, [])

  useEffect(() => {
    if (!board || !entry || entryChecked.current) return
    entryChecked.current = true
    if (!board.nodes.some(node => node.id === entry.nodeId)) showToast('目标节点已不存在或不可访问，已打开组织面板')
  }, [board, entry, showToast])

  const applyBoard = useCallback((snapshot: BoardSnapshot) => {
    if (latestBoard.current && snapshot.revision < latestBoard.current.revision) return
    if (latestBoard.current && [...latestBoard.current.capabilities].sort().join(',') !== [...snapshot.capabilities].sort().join(',')) window.dispatchEvent(new CustomEvent('coworker-members-changed'))
    latestBoard.current = snapshot
    setBoard(snapshot); setNodes(snapshot.nodes); setEdges(snapshot.edges)
    setSelected(prev => prev?.type === 'node' && !snapshot.nodes.some(n => n.id === prev.id) || prev?.type === 'edge' && !snapshot.edges.some(e => e.id === prev.id) || prev?.type === 'group' && !snapshot.layout.groups.some(g => g.id === prev.id) ? null : prev)
    setLoadError(''); setLoading(false)
  }, [])
  const loadData = useCallback(() => boardRefresh.current?.refresh() ?? Promise.reject(Object.assign(new Error('面板尚未就绪'), { code: 'ERR_CANCELED' })), [])
  useEffect(() => {
    const reader = createSnapshotRefresh({
      read: boardApi.get, apply: applyBoard, signal: getRequestScope().signal,
      events: window, eventNames: [BOARD_REFRESH_EVENT, 'online', 'focus', 'coworker-realtime-connected'],
      visibility: document, visible: () => document.visibilityState !== 'hidden',
      interval: 3000,
      error: (error: any) => {
        if (error.response?.status === 403) {
          setBoard(null); latestBoard.current = null; setNodes([]); setEdges([]); setSelected(null); setActiveEdges({})
          window.dispatchEvent(new CustomEvent('coworker-members-changed'))
        }
        setLoadError(error.response?.data?.error || '组织面板同步失败，请重新加载'); setLoading(false)
      },
    })
    boardRefresh.current = reader
    return () => { reader.stop(); if (boardRefresh.current === reader) boardRefresh.current = undefined }
  }, [applyBoard])

  const handleWsEvent = useCallback((topic: string, data: unknown) => {
    const d = data as Record<string, unknown>
    if (topic.endsWith('/board') || topic.endsWith('/permissions')) { if (topic.endsWith('/permissions')) window.dispatchEvent(new CustomEvent('coworker-members-changed')); window.dispatchEvent(new CustomEvent(BOARD_REFRESH_EVENT)); return }
    if (topic.includes('/status')) {
      // Status events have no durable ordering version. Use them to invalidate
      // the snapshot, never let a delayed event overwrite current database state.
      if (typeof d.nodeId === 'string') {
        window.dispatchEvent(new CustomEvent(BOARD_REFRESH_EVENT))
        window.dispatchEvent(new CustomEvent('coworker-node-state', { detail: { nodeIds: [d.nodeId] } }))
      }
    }
    if (topic.includes('/edge-activity')) {
      const src = d.sourceNodeId as string
      const tgt = d.targetNodeId as string
      const msgType = (d.messageType as string) || 'CHAT'
      const attachments = d.attachments as string | null
      const key = `${src}->${tgt}`
      if (!src || !tgt) return
      setActiveEdges(prev => ({ ...prev, [key]: recordEdgeActivity(prev[key], msgType, !!attachments, Date.now()) }))
      window.dispatchEvent(new CustomEvent('coworker-node-activity', {
        detail: { nodeIds: [src, tgt] },
      }))
    }
    if (topic.includes('/message')) {
      window.dispatchEvent(new CustomEvent('coworker-node-activity', {
        detail: { nodeIds: [d.fromNodeId, d.toNodeId].filter(Boolean) },
      }))
    }
    if (topic.includes('/xiaohongshu/')) window.dispatchEvent(new CustomEvent('coworker-xhs-sync', { detail: d }))
    if (topic.includes('/canvas/generation/')) {
      window.dispatchEvent(new CustomEvent('coworker-canvas-generation-progress', { detail: d }))
    }
  }, [])

  // Clear short-lived delivery feedback independently of task execution status.
  useEffect(() => {
    const interval = setInterval(() => {
      setActiveEdges(prev => {
        const now = Date.now()
        const next: typeof prev = {}
        for (const [k, v] of Object.entries(prev)) {
          if (v.expiry > now) next[k] = v
        }
        return Object.keys(next).length === Object.keys(prev).length ? prev : next
      })
    }, 1000)
    return () => clearInterval(interval)
  }, [])

  const { syncNodes, subscribeToTopic } = useWebSocket(handleWsEvent)
  useEffect(() => { syncNodes(nodes) }, [nodes, syncNodes])

  useEffect(() => {
    const board = subscribeToTopic('/topic/board'), permissions = subscribeToTopic('/topic/permissions')
    return () => { board(); permissions() }
  }, [subscribeToTopic])

  const openCreateNode = (type: NodeType = 'AI') => {
    if (!canEdit) return
    setNewNodeType(type)
    setNewNodeName('')
    setCreateNodeOpen(true)
  }

  const handleAddNode = async (event: React.FormEvent) => {
    event.preventDefault()
    if (!canEdit || !newNodeName.trim()) return
    setCreatingNode(true)
    try {
      const managedNodeIds = new Set(edges.map(edge => edge.targetNodeId))
      const rootCount = nodes.filter(node => !managedNodeIds.has(node.id)).length
      const positionX = 140 + (rootCount % 4) * 290
      const positionY = 100 + Math.floor(rootCount / 4) * 190
      await nodeApi.create({
        name: newNodeName.trim(),
        type: newNodeType,
        positionX,
        positionY,
      })
      await loadData()
      setCreateNodeOpen(false)
      showToast('已创建独立节点')
    } catch (error: any) {
      showToast(error.response?.data?.error || '创建节点失败')
    } finally {
      setCreatingNode(false)
    }
  }

  const handleNodeUpdate = (_updated: AINode) => {
    void loadData().catch(() => {})
  }

  const handleNodeDelete = (nodeId: string) => {
    setNodes(prev => prev.filter(n => n.id !== nodeId))
    setEdges(prev => prev.filter(e => e.sourceNodeId !== nodeId && e.targetNodeId !== nodeId))
    if (selected?.type === 'node' && selected.id === nodeId) setSelected(null)
  }

  const handleMultiNodeDelete = useCallback(async (ids: string[]) => {
    for (const id of new Set(ids)) { await nodeApi.delete(id); await loadData() }
  }, [loadData])
  const handleEdgeCreate = async (sourceId: string, targetId: string, handles?: { sh?: string; th?: string }) => {
    await edgeApi.create(sourceId, targetId, handles)
    await loadData()
  }
  const handleEdgeDelete = async (edgeId: string) => { await edgeApi.delete(edgeId); await loadData() }
  const saveLayout = useCallback(async (revision: number, layout: BoardLayout, positions: NodePositions = {}) => {
    try { await boardApi.save(revision, layout, positions); await loadData() }
    catch (error) { await loadData().catch(() => {}); throw error }
  }, [loadData])
  const handleCanvasGenerated = useCallback((result: CanvasGenerationResult) => {
    void loadData().catch(() => {}); showToast(result.summary)
  }, [loadData, showToast])

  const retryBoard = () => {
    if (!board) setLoading(true)
    void loadData().catch(() => {})
  }

  return (
    <OrganizationCapabilitiesProvider capabilities={board?.capabilities || []}><div className="app">
      {header}
      {loading ? <div className="loading">正在加载组织面板…</div> : loadError && !board ? <div className="loading" role="alert">{loadError}<button onClick={retryBoard}>重新加载</button></div> : <>
      {loadError && <div className="workspace-sync-warning" role="status"><span>连接暂时中断，正在尝试恢复。已保留当前内容，状态可能不是最新。</span><button onClick={retryBoard}>立即重试</button></div>}
      <div className="app-body">
        <aside className="workspace-nav">
          <button className="workspace-nav-main" data-active={workspaceView === 'canvas'} onClick={() => setWorkspaceView('canvas')}>▦ <span>组织画布</span><b>{nodes.filter(n => n.status === 'PROCESSING').length || ''}</b></button>
          <div className="workspace-nav-section"><small>组织</small><button data-active={workspaceView === 'activity'} onClick={() => setWorkspaceView('activity')}>◎ <span>协作活动</span></button><button data-active={workspaceView === 'history'} onClick={() => setWorkspaceView('history')}>▤ <span>对话历史</span></button><button data-active={workspaceView === 'create'} onClick={() => setWorkspaceView('create')}>＋ <span>AI 创造</span></button><button data-active={workspaceView === 'optimize'} onClick={() => setWorkspaceView('optimize')}>✦ <span>提示词优化</span></button><button data-active={workspaceView === 'goals'} onClick={() => setWorkspaceView('goals')}>◉ <span>目标与任务</span></button></div>
          <div className="workspace-nav-section node-list"><small>节点 <b>{nodes.length}</b></small>{nodes.map(node => { const identity = nodeIdentity(node); return <button key={node.id} onClick={() => { setWorkspaceView('canvas'); setSelected({ type: 'node', id: node.id }) }}><i data-type={node.type} title={identity.label}>{identity.mark}</i><span>{node.name}</span><em data-status={node.status} /></button> })}</div>
          {canEdit && <button className="workspace-nav-create" onClick={() => openCreateNode('AI')}>＋ 创建节点</button>}
        </aside>
        <div style={{ flex: 1, position: 'relative', minWidth: 0 }}>
          {workspaceView === 'canvas' && board && <Canvas
            board={{ ...board, nodes, edges }} selected={selected} activeEdges={activeEdges} canEdit={canEdit}
            onSelect={setSelected} onSave={saveLayout} onEdgeCreate={handleEdgeCreate}
            onEdgeDelete={handleEdgeDelete} onNodesDelete={handleMultiNodeDelete}
          />}
          {workspaceView === 'activity' && <ActivityFeed key="activity" fullPage hideModeSwitch initialMode="activity" nodes={nodes} edges={edges} onCanvasGenerated={handleCanvasGenerated} subscribeToTopic={subscribeToTopic} />}
          {workspaceView === 'history' && <ConversationHistory nodes={nodes} />}
          {workspaceView === 'create' && <ActivityFeed key="create" fullPage hideModeSwitch initialMode="create" nodes={nodes} edges={edges} onCanvasGenerated={handleCanvasGenerated} subscribeToTopic={subscribeToTopic} />}
          {workspaceView === 'optimize' && <ActivityFeed key="optimize" fullPage hideModeSwitch initialMode="optimize" nodes={nodes} edges={edges} onCanvasGenerated={handleCanvasGenerated} subscribeToTopic={subscribeToTopic} />}
          {workspaceView === 'goals' && <RuntimeOverview nodes={nodes} />}
        </div>
        {workspaceView === 'canvas' && <Sidebar
          entry={entry}
          selected={selected}
          nodes={nodes}
          edges={edges}
          onNodeUpdate={handleNodeUpdate}
          onNodeDelete={handleNodeDelete}
          onEdgeDelete={handleEdgeDelete}
          onClose={() => setSelected(null)}
        />}
      </div>
      </>}
      {toast && <div className="canvas-toast">{toast}</div>}
      {createNodeOpen && canEdit && <div className="node-create-backdrop" onMouseDown={event => { if (event.target === event.currentTarget) setCreateNodeOpen(false) }}>
        <form className="node-create-dialog" onSubmit={handleAddNode}>
          <button className="node-create-close" type="button" onClick={() => setCreateNodeOpen(false)} aria-label="关闭">×</button>
          <span className="node-create-kicker">添加节点</span>
          <h2>创建新节点</h2>
          <p>选择真人或 AI 节点，再在画布上连线分配任务。</p>
          <label><span>节点名称</span><input value={newNodeName} onChange={event => setNewNodeName(event.target.value)} placeholder="例如：产品负责人" autoFocus required /></label>
          <label><span>节点类型</span><div className="node-type-options"><button type="button" data-active={newNodeType === 'AI'} onClick={() => setNewNodeType('AI')}>AI 节点</button><button type="button" data-active={newNodeType === 'HUMAN'} onClick={() => setNewNodeType('HUMAN')}>真人节点</button></div></label>
          <button className="node-create-submit" type="submit" disabled={creatingNode || !newNodeName.trim()}>{creatingNode ? '正在创建…' : '创建节点'}<b>→</b></button>
        </form>
      </div>}
    </div></OrganizationCapabilitiesProvider>
  )
}
