import 'reactflow/dist/style.css'
import React, { useCallback, useMemo, useState, useEffect, useRef } from 'react'
import ReactFlow, { Node, Background, Controls, Connection, NodeMouseHandler, EdgeMouseHandler, ConnectionMode, useNodesState, NodeChange } from 'reactflow'
import type { SelectedEntity } from '../../shared/types'
import DepartmentPanel from './DepartmentPanel'
import NodeCard from './nodes/NodeCard'
import GroupNode from './nodes/GroupNode'
import AnimatedDataEdge from './edges/AnimatedDataEdge'
import CanvasToast from './CanvasToast'
import type { ActiveEdgeState } from './canvasTypes'
import type { BoardLayout, BoardSnapshot, NodePositions } from './boardTypes'
import { buildFlowEdges, buildFlowNodes } from './flowElements'
import { useCanvasToast } from './hooks/useCanvasToast'

const nodeTypes = { aiNode: NodeCard, group: GroupNode }
const edgeTypes = { dataEdge: AnimatedDataEdge }
interface CanvasProps {
  board: BoardSnapshot
  selected: SelectedEntity
  activeEdges: Record<string, ActiveEdgeState>
  canEdit: boolean
  onSelect: (entity: SelectedEntity) => void
  onSave: (revision: number, layout: BoardLayout, positions?: NodePositions) => Promise<void>
  onEdgeCreate: (source: string, target: string, handles?: { sh?: string; th?: string }) => Promise<void>
  onEdgeDelete: (id: string) => Promise<void>
  onNodesDelete: (ids: string[]) => Promise<void>
}
export default function Canvas({ board, selected, activeEdges, canEdit, onSelect, onSave, onEdgeCreate, onEdgeDelete, onNodesDelete }: CanvasProps) {
  const [draft, setDraft] = useState<BoardLayout | null>(null)
  const [saving, setSaving] = useState(false)
  const [interaction, setInteraction] = useState(false)
  const [zoom, setZoom] = useState(1)
  const base = useRef<BoardSnapshot | null>(null)
  const latest = useRef(board); latest.current = board
  const mounted = useRef(true)
  const resizeCleanup = useRef<(() => void) | null>(null)
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; resizeCleanup.current?.() } }, [])
  const { toast, showToast } = useCanvasToast()
  const layout = draft || board.layout
  const editable = canEdit && !saving
  const begin = useCallback(() => {
    if (!base.current) { base.current = latest.current; setInteraction(true) }
  }, [])
  const finish = () => { base.current = null; setInteraction(false); setDraft(null) }
  const commit = useCallback(async (next: BoardLayout, positions: NodePositions = {}) => {
    if (!mounted.current || !canEdit || saving) return false
    const source = base.current || latest.current
    const positionsChanged = Object.entries(positions).some(([id, point]) => { const node = source.nodes.find(item => item.id === id); return !node || node.positionX !== point.x || node.positionY !== point.y })
    if (JSON.stringify(next) === JSON.stringify(source.layout) && !positionsChanged) { finish(); return true }
    const revision = source.revision
    setSaving(true); setDraft(next)
    try { await onSave(revision, next, positions); return true }
    catch (error: any) { showToast(error.response?.data?.error || error.message || '保存失败，本次修改未保存'); return false }
    finally { setSaving(false); finish() }
  }, [canEdit, saving, onSave, showToast])
  const rename = useCallback((id: string, label: string) => {
    const source = (base.current || latest.current).layout
    const clean = label.trim()
    if (!clean || source.groups.find(g => g.id === id)?.label === clean) { finish(); return }
    void commit({ ...source, groups: source.groups.map(g => g.id === id ? { ...g, label: clean } : g) })
  }, [commit])
  const deleteGroups = useCallback(async (ids: string[]) => {
    begin()
    const source = base.current!.layout
    const memberships = Object.fromEntries(Object.entries(source.memberships).filter(([, group]) => !ids.includes(group)))
    const saved = await commit({ ...source, groups: source.groups.filter(g => !ids.includes(g.id)), memberships })
    if (saved) onSelect(null)
    return saved
  }, [begin, commit, onSelect])
  const resize = useCallback((id: string, mx: number, my: number) => {
    if (!editable) return
    begin()
    const source = base.current!.layout
    const group = source.groups.find(g => g.id === id)
    if (!group) { finish(); return }
    let next = source
    const move = (event: MouseEvent) => {
      next = { ...source, groups: source.groups.map(g => g.id === id ? { ...g, width: Math.max(150, Math.min(20000, group.width + (event.clientX - mx) / zoom)), height: Math.max(80, Math.min(20000, group.height + (event.clientY - my) / zoom)) } : g) }
      setDraft(next)
    }
    const cleanup = () => { window.removeEventListener('mousemove', move); window.removeEventListener('mouseup', up) }
    const up = () => { cleanup(); resizeCleanup.current = null; void commit(next) }
    resizeCleanup.current = cleanup
    window.addEventListener('mousemove', move); window.addEventListener('mouseup', up, { once: true })
  }, [editable, begin, commit, zoom])
  const callbacks = useMemo(() => ({ onResizeStart: resize, onLabelChange: rename, onDelete: (id: string) => deleteGroups([id]), onSelect: (id: string) => onSelect({ type: 'group', id }), onEditStart: begin, canEdit: editable }), [resize, rename, deleteGroups, onSelect, begin, editable])
  const flowNodes = useMemo(() => buildFlowNodes({ groups: layout.groups, aiNodes: board.nodes, memberships: layout.memberships, selected, callbacks }), [layout, board.nodes, selected, callbacks])
  const [nodes, setNodes, applyNodesChange] = useNodesState(flowNodes)
  useEffect(() => { if (!interaction || draft) setNodes(flowNodes) }, [flowNodes, interaction, draft, setNodes])
  const edges = useMemo(() => buildFlowEdges(board.edges, activeEdges, selected).map(edge => ({ ...edge, sourceHandle: layout.edgeHandles[edge.id]?.sh || edge.sourceHandle, targetHandle: layout.edgeHandles[edge.id]?.th || edge.targetHandle })), [board.edges, activeEdges, selected, layout.edgeHandles])
  const selectedNodes = nodes.filter(n => n.selected && n.type !== 'group').map(n => n.id)
  const selectedGroups = nodes.filter(n => n.selected && n.type === 'group').map(n => n.id)
  const handleNodesChange = useCallback((changes: NodeChange[]) => {
    // Deletions go through explicit authorized actions; readonly still permits local selection.
    applyNodesChange(changes.filter(c => c.type !== 'remove' && (editable || c.type !== 'position')))
  }, [applyNodesChange, editable])
  const onNodeClick: NodeMouseHandler = useCallback((_, node) => onSelect({ type: node.type === 'group' ? 'group' : 'node', id: node.id }), [onSelect])
  const onEdgeClick: EdgeMouseHandler = useCallback((_, edge) => onSelect({ type: 'edge', id: edge.id }), [onSelect])
  const dragStop = useCallback((_: unknown, node: Node, dragged: Node[]) => {
    if (!editable) { finish(); return }
    const source = base.current || latest.current
    let next: BoardLayout = { ...source.layout, memberships: { ...source.layout.memberships }, groups: [...source.layout.groups] }
    const positions: NodePositions = {}
    const moved = dragged.length ? dragged : [node]
    const movedGroups = new Set(moved.filter(n => n.type === 'group').map(n => n.id))
    for (const item of moved) {
      if (item.type === 'group') {
        const old = source.layout.groups.find(g => g.id === item.id)
        if (!old) continue
        next.groups = next.groups.map(g => g.id === item.id ? { ...g, position: item.position } : g)
        const dx = item.position.x - old.position.x, dy = item.position.y - old.position.y
        source.nodes.filter(n => source.layout.memberships[n.id] === item.id).forEach(n => { positions[n.id] = { x: n.positionX + dx, y: n.positionY + dy } })
      }
    }
    for (const item of moved) {
      if (item.type === 'group' || movedGroups.has(source.layout.memberships[item.id])) continue
      const abs = (item as Node & { positionAbsolute?: { x: number; y: number } }).positionAbsolute || item.position
      positions[item.id] = abs
      const group = next.groups.find(g => abs.x > g.position.x && abs.x < g.position.x + g.width && abs.y > g.position.y && abs.y < g.position.y + g.height)
      if (group) next.memberships[item.id] = group.id
      else delete next.memberships[item.id]
    }
    void commit(next, positions)
  }, [editable, commit])
  const connect = useCallback(async (params: Connection) => {
    if (!editable || !params.source || !params.target) return
    setSaving(true)
    try { await onEdgeCreate(params.source, params.target, { sh: params.sourceHandle || undefined, th: params.targetHandle || undefined }) }
    catch (error: any) { showToast(error.response?.data?.error || '创建连线失败') }
    finally { setSaving(false) }
  }, [editable, onEdgeCreate, showToast])
  const removeEdge: EdgeMouseHandler = useCallback(async (_, edge) => {
    if (!editable) return
    setSaving(true)
    try { await onEdgeDelete(edge.id) }
    catch (error: any) { showToast(error.response?.data?.error || '删除连线失败') }
    finally { setSaving(false) }
  }, [editable, onEdgeDelete, showToast])
  return <div style={{ flex: 1, height: '100%', position: 'relative' }}>
    <ReactFlow nodes={nodes} edges={edges} nodeTypes={nodeTypes} edgeTypes={edgeTypes}
      onNodesChange={handleNodesChange} onNodeClick={onNodeClick} onEdgeClick={onEdgeClick} onPaneClick={() => onSelect(null)}
      onNodeDragStart={begin} onNodeDragStop={dragStop} onConnect={connect} onEdgeDoubleClick={removeEdge}
      onMove={(_, viewport) => setZoom(viewport.zoom)} nodesDraggable={editable} nodesConnectable={editable}
      connectionMode={ConnectionMode.Loose} selectionOnDrag panOnDrag={[1, 2]} deleteKeyCode={null} proOptions={{ hideAttribution: true }}>
      <Background color="var(--canvas-dot)" gap={24} /><Controls showInteractive={false} />
    </ReactFlow>
    <div style={{ position: 'absolute', top: 12, left: 12, display: 'flex', gap: 10, alignItems: 'center', zIndex: 10 }}>
      {canEdit && <button disabled={saving} onClick={() => {
        begin(); const source = base.current!.layout
        void commit({ ...source, groups: [...source.groups, { id: `group-${crypto.randomUUID()}`, label: '新部门', position: { x: 100 + source.groups.length * 30, y: 100 + source.groups.length * 30 }, width: 320, height: 240 }] })
      }} style={toolButton}>＋ 创建部门</button>}
      <span role="status" style={{ color: "var(--text)", fontSize: 11, background: "var(--raised)", padding: '5px 8px', borderRadius: 5 }}>{saving ? '正在保存…' : canEdit ? `共享面板 · 版本 ${board.revision}` : '共享面板 · 只读'}</span>
    </div>
    {editable && (selectedNodes.length > 0 || selectedGroups.length > 0) && <button style={{ ...toolButton, position: 'absolute', top: 12, right: 12, zIndex: 10, color: "var(--danger)" }} onClick={async () => {
      if (!window.confirm('删除所选节点及部门？节点的关联业务数据将按服务端规则处理。')) return
      if (selectedGroups.length && !(await deleteGroups(selectedGroups))) return
      if (!selectedNodes.length) return
      setSaving(true)
      try { await onNodesDelete(selectedNodes) } catch (error: any) { showToast(error.response?.data?.error || '删除失败') } finally { setSaving(false) }
    }}>删除所选 ({selectedNodes.length + selectedGroups.length})</button>}
    {selected?.type === 'group' && (() => {
      const group = layout.groups.find(g => g.id === selected.id)
      return group ? <DepartmentPanel group={group} members={board.nodes.filter(n => layout.memberships[n.id] === group.id)} canEdit={editable} onEditStart={begin} onClose={() => onSelect(null)} onRename={rename} onDelete={id => deleteGroups([id])} /> : null
    })()}
    {toast && <CanvasToast msg={toast} />}
  </div>
}
const toolButton: React.CSSProperties = { background: "var(--raised)", color: "var(--text)", border: "1px solid var(--border)", borderRadius: 6, padding: '5px 12px', fontSize: 12, cursor: 'pointer' }
