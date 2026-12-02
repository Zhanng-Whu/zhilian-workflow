import React, { useState, useRef, useEffect } from 'react'
import type { AINode, AIEdge, SelectedEntity } from '../../shared/types'
import { deferredFeature } from '../../shared/ui/deferredFeature'
import type { WorkspaceEntry } from '../spaces/workspaceEntry'

const HumanNodePanel = deferredFeature(() => import('../nodes/HumanNodePanel'))
const AINodePanel = deferredFeature(() => import('../nodes/AINodePanel'))
const XiaohongshuNodePanel = deferredFeature(() => import('../nodes/XiaohongshuNodePanel'))
const EdgePanel = deferredFeature(() => import('../edges/EdgePanel'))

interface SidebarProps {
  entry?: WorkspaceEntry
  selected: SelectedEntity
  nodes: AINode[]
  edges: AIEdge[]
  onNodeUpdate: (node: AINode) => void
  onNodeDelete: (nodeId: string) => void
  onEdgeDelete: (edgeId: string) => void
  onClose: () => void
}

export default function Sidebar({
  selected, nodes, edges, entry,
  onNodeUpdate, onNodeDelete, onEdgeDelete, onClose,
}: SidebarProps) {
  const [width, setWidth] = useState(440)
  const isResizing = useRef(false)

  useEffect(() => {
    const handleMouseMove = (e: MouseEvent) => {
      if (!isResizing.current) return
      const newWidth = document.body.clientWidth - e.clientX
      if (newWidth > 300 && newWidth < 800) {
        setWidth(newWidth)
      }
    }
    const handleMouseUp = () => { isResizing.current = false }
    document.addEventListener('mousemove', handleMouseMove)
    document.addEventListener('mouseup', handleMouseUp)
    return () => {
      document.removeEventListener('mousemove', handleMouseMove)
      document.removeEventListener('mouseup', handleMouseUp)
    }
  }, [])

  // 部门（分组）有独立的右侧面板，由 Canvas 渲染，这里不处理
  if (!selected || selected.type === 'group') return null

  const getNode = (id: string) => nodes.find(n => n.id === id)

  return (
    <div className="node-detail-sidebar" style={{
      width,
      position: 'relative',
      background: 'var(--surface)',
      backdropFilter: 'blur(12px)',
      boxShadow: '0 4px 30px rgba(0, 0, 0, 0.05)',
      borderLeft: '1px solid rgba(255, 255, 255, 0.5)',
      display: 'flex',
      flexDirection: 'column',
      overflow: 'hidden',
      flexShrink: 0,
    }}>
      <div 
        onMouseDown={() => { isResizing.current = true }}
        style={{
          position: 'absolute', left: 0, top: 0, bottom: 0, width: 6,
          cursor: 'ew-resize', zIndex: 10, background: 'transparent'
        }} 
      />
      <div style={{
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'space-between',
        padding: '10px 16px',
        borderBottom: "1px solid var(--border)",
        background: 'var(--surface)',
      }}>
        <span style={{ fontSize: 13, fontWeight: 600, color: "var(--primary)" }}>
          {selected.type === 'node'
            ? (getNode(selected.id)?.type === 'HUMAN' ? '真人节点' : getNode(selected.id)?.type === 'INTEGRATION' ? '小红书外部节点' : 'AI 节点')
            : '↔ 连线详情'}
        </span>
        <button
          aria-label="关闭节点详情"
          onClick={onClose}
          style={{ background: 'transparent', color: "var(--muted)", fontSize: 16, padding: '2px 6px' }}
        >
          ✕
        </button>
      </div>
      <div style={{ flex: 1, minHeight: 0, overflow: 'hidden' }}>
        {selected.type === 'node' && (() => {
          const node = getNode(selected.id)
          if (!node) return null
          if (node.type === 'HUMAN') {
            return (
              <HumanNodePanel
                initialView={entry?.nodeId === node.id ? entry.panel : undefined}
                key={node.id}
                node={node}
                nodes={nodes}
                edges={edges}
                onNodeUpdate={onNodeUpdate}
                onNodeDelete={onNodeDelete}
              />
            )
          }
          if (node.type === 'INTEGRATION') {
            return <XiaohongshuNodePanel key={node.id} node={node} onNodeDelete={onNodeDelete} />
          }
          return (
            <AINodePanel
              key={node.id}
              node={node}
              nodes={nodes}
              edges={edges}
              onNodeUpdate={onNodeUpdate}
              onNodeDelete={onNodeDelete}
            />
          )
        })()}
        {selected.type === 'edge' && (() => {
          const edge = edges.find(e => e.id === selected.id)
          if (!edge) return null
          return (
            <EdgePanel
              edge={edge}
              nodes={nodes}
              onEdgeDelete={onEdgeDelete}
            />
          )
        })()}
      </div>
    </div>
  )
}
