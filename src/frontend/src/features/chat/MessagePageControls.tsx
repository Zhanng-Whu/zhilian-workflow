import type { useMessageHistory } from './useMessageHistory'

export function MessagePageControls({ history }: { history: ReturnType<typeof useMessageHistory> }) {
  return <div className="message-page-controls">
    {history.hasNewPage && <div role="status">有一批新消息，当前历史阅读位置已保留。<button onClick={history.showLatest}>查看最新消息</button></div>}
    {history.loading ? <span role="status">正在加载消息…</span> : history.hasMore ? <button disabled={history.loadingOlder} onClick={() => void history.loadOlder()}>{history.loadingOlder ? '正在加载更早消息…' : '加载更早消息'}</button> : history.messages.length > 0 ? <span>已加载到最早记录</span> : null}
  </div>
}
