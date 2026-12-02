import { createLiveSnapshot } from '../../shared/lib/liveSnapshot'
import type { XiaohongshuConnectionStatus } from '../../shared/types'

/** One status read at a time. A login action invalidates any older read/error. */
export function createXhsStatusMonitor(options: {
  read: () => Promise<XiaohongshuConnectionStatus>
  apply: (status: XiaohongshuConnectionStatus) => void
  error: (error: unknown) => void
  settled: () => void
  signal: AbortSignal
  events: EventTarget
  visibility: EventTarget
  visible: () => boolean
}) {
  let revision = 0, busy = false, active = !options.signal.aborted
  const stopReads = createLiveSnapshot({ ...options, interval: 2500,
    read: async () => {
      const version = revision
      if (busy) return null
      try { return { version, status: await options.read() } }
      catch (error) { if (version === revision && !busy) throw error; return null }
    },
    apply: value => {
      if (value && value.version === revision && !busy) { options.apply(value.status); options.settled() }
    },
    error: error => { options.error(error); options.settled() },
  })
  return {
    stop: () => { active = false; revision++; stopReads() },
    runAction: async (action: () => Promise<XiaohongshuConnectionStatus>) => {
      if (!active || options.signal.aborted || busy) return
      busy = true; revision++
      try {
        const status = await action()
        if (active && !options.signal.aborted) options.apply(status)
      } catch (error) {
        if (active && !options.signal.aborted) options.error(error)
      } finally {
        revision++; busy = false
        if (active && !options.signal.aborted) options.settled()
      }
    },
  }
}

export function xhsLoginPresentation(status: XiaohongshuConnectionStatus | null, connectionError = '') {
  const uncertain = !status || status.authStatus === 'UNKNOWN' || status.authStatus === 'ERROR'
  return {
    uncertain,
    title: uncertain ? '暂时无法确认登录状态' : '使用小红书扫码登录',
    detail: uncertain ? '请先刷新连接状态，暂时无需重新扫码' : status.authStatus === 'QR_PENDING' ? '等待扫码确认' : status.authStatus === 'EXPIRED' ? '登录已失效' : '本节点绑定一个独立账号',
    authenticatedLabel: (connectionError || status?.lastError) ? '登录信息已保留 · 连接待恢复' : '已登录',
  }
}
