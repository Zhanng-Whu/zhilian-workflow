import { api } from '../../shared/api/client'
import { getRequestScope } from '../../shared/api/scope'
import type { BoardLayout, BoardSnapshot, NodePositions } from './boardTypes'

let known: { generation: number; revision: number } | undefined
export const BOARD_REFRESH_EVENT = 'coworker-board-refresh'
export function rememberBoard(snapshot: BoardSnapshot) {
  const scope = getRequestScope()
  if (snapshot.workspaceId !== scope.workspaceId) return
  if (!known || known.generation !== scope.generation || snapshot.revision >= known.revision) known = { generation: scope.generation, revision: snapshot.revision }
}
export function boardRevision(): number | undefined {
  return known?.generation === getRequestScope().generation ? known.revision : undefined
}
function topologyWrite(url: string, method: string) {
  return ['post', 'put', 'patch', 'delete'].includes(method) && (/^\/(nodes|edges)(\/[^/]+)?$/.test(url) || /^\/canvas\/(auto-create|plan|apply)$/.test(url))
}
// Keep all topology editors (including the node sidebar) on the authoritative board version.
api.interceptors.request.use(config => {
  if (topologyWrite(String(config.url || ''), String(config.method || '').toLowerCase())) {
    const revision = boardRevision()
    if (revision === undefined) throw new Error('请先重新加载组织面板后再修改')
    if (!config.headers['If-Match']) config.headers['If-Match'] = `"${revision}"`
  }
  return config
})
api.interceptors.response.use(response => {
  if (topologyWrite(String(response.config.url || ''), String(response.config.method || '').toLowerCase())) {
    const revision = Number(String(response.headers.etag || '').replace(/"/g, ''))
    if (response.headers.etag && Number.isSafeInteger(revision)) known = { generation: getRequestScope().generation, revision: Math.max(boardRevision() || 0, revision) }
    window.dispatchEvent(new CustomEvent(BOARD_REFRESH_EVENT))
  }
  return response
}, error => {
  const url = String(error.config?.url || '')
  if (error.response?.status === 409 && (url === '/board' || /^\/(nodes|edges)(\/[^/]+)?$/.test(url) || /^\/canvas\/(auto-create|plan|apply)$/.test(url))) {
    error.response.data = { ...error.response.data, error: '其他成员已更新面板，你的修改未保存。已加载最新内容，请确认后重新编辑。' }
  }
  const method = String(error.config?.method || '').toLowerCase()
  const boardWrite = (url === '/board' && method === 'put') || topologyWrite(url, method)
  // A denied board GET must not schedule another denied GET indefinitely.
  if (boardWrite && [403, 409, 428].includes(error.response?.status)) window.dispatchEvent(new CustomEvent(BOARD_REFRESH_EVENT))
  return Promise.reject(error)
})
export const boardApi = {
  async get() { const { data } = await api.get<BoardSnapshot>('/board', { timeout: 15_000 }); rememberBoard(data); return data },
  async save(expectedRevision: number, layout: BoardLayout, nodePositions: NodePositions = {}) {
    const { data } = await api.put<BoardSnapshot>('/board', { expectedRevision, layout, nodePositions })
    rememberBoard(data)
    return data
  },
}
