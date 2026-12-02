import type { AINode } from '../types'

type NodeIdentitySource = Pick<AINode, 'type' | 'integrationProvider'>

export function nodeIdentity(node?: NodeIdentitySource) {
  if (node?.type === 'HUMAN') {
    return { mark: '协', label: '真人协作者' }
  }
  if (node?.type === 'INTEGRATION') {
    return node.integrationProvider === 'XIAOHONGSHU'
      ? { mark: '书', label: '小红书平台服务' }
      : { mark: '接', label: '平台接入服务' }
  }
  return { mark: 'AI', label: 'AI 智能节点' }
}
