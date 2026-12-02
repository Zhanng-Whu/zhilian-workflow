import { useEffect, useRef, useCallback } from 'react'
import { Client } from '@stomp/stompjs'
import SockJS from 'sockjs-client'
import { getAuthToken } from '../api/client'
import { getRequestScope } from '../api/scope'
import { createTopicSubscriptions } from '../lib/topicSubscriptions'

export function useWebSocket(onEvent: (topic: string, data: unknown) => void) {
  const clientRef = useRef<Client | null>(null)
  const onEventRef = useRef(onEvent)
  onEventRef.current = onEvent
  const scopeRef = useRef(getRequestScope())
  const ownerSequence = useRef(0)
  const subscriptions = useRef<ReturnType<typeof createTopicSubscriptions>>()
  if (!subscriptions.current) subscriptions.current = createTopicSubscriptions(scopeRef.current.workspaceId, scopeRef.current.signal,
    (topic, data) => onEventRef.current(topic, data),
    () => window.dispatchEvent(new CustomEvent('coworker-realtime-error')))

  const subscribeToTopic = useCallback((topic: string) => {
    const owner = `consumer:${++ownerSequence.current}`
    const manager = subscriptions.current!
    manager.replace(owner, [topic])
    return () => manager.replace(owner, [])
  }, [])
  const syncNodes = useCallback((nodes: Array<{ id: string; integrationProvider?: string }>) => {
    subscriptions.current!.replace('topology', nodes.flatMap(node => [
      ...['status', 'message', 'artifact', 'edge-activity'].map(event => `/topic/nodes/${node.id}/${event}`),
      ...(node.integrationProvider === 'XIAOHONGSHU' ? [`/topic/xiaohongshu/${node.id}`] : []),
    ]))
  }, [])

  useEffect(() => {
    const snapshot = scopeRef.current, manager = subscriptions.current!
    if (snapshot.signal.aborted || !snapshot.workspaceId || !getAuthToken()) return
    let active = true
    const current = () => active && !snapshot.signal.aborted && clientRef.current === client
    const client = new Client({
      webSocketFactory: () => new SockJS('/ws'),
      connectHeaders: { Authorization: `Bearer ${getAuthToken()}`, 'X-Workspace-Id': snapshot.workspaceId },
      reconnectDelay: 3000,
      beforeConnect: () => {
        if (!current()) { void client.deactivate(); return }
        client.connectHeaders = { Authorization: `Bearer ${getAuthToken()}`, 'X-Workspace-Id': snapshot.workspaceId }
      },
      onConnect: () => {
        if (!current()) { void client.deactivate(); return }
        manager.connect(client)
        window.dispatchEvent(new CustomEvent('coworker-realtime-connected'))
      },
      onWebSocketClose: () => {
        if (!current()) return
        manager.disconnect()
        window.dispatchEvent(new CustomEvent('coworker-realtime-error'))
      },
      onStompError: () => { if (current()) window.dispatchEvent(new CustomEvent('coworker-realtime-error')) },
    })
    clientRef.current = client
    const stop = () => { active = false; manager.clear(); void client.deactivate() }
    snapshot.signal.addEventListener('abort', stop, { once: true })
    client.activate()
    return () => {
      snapshot.signal.removeEventListener('abort', stop)
      stop()
      if (clientRef.current === client) clientRef.current = null
    }
  }, [])
  return { syncNodes, subscribeToTopic }
}
