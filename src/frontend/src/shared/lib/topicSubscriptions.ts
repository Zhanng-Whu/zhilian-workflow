interface Subscription { unsubscribe(): void }
export interface TopicClient {
  connected: boolean
  subscribe(topic: string, callback: (message: { body: string }) => void): Subscription
}

/** Desired subscriptions belong to mounted consumers, not to a socket session.
 * Reconnect only the current set; fence callbacks from old sessions and owners. */
export function createTopicSubscriptions(workspaceId: string, signal: AbortSignal,
  receive: (topic: string, data: unknown) => void, failed: () => void = () => {}) {
  const owners = new Map<string, Set<string>>()
  const live = new Map<string, Subscription>()
  let client: TopicClient | undefined, epoch = 0
  const normalize = (topic: string) => {
    const prefix = `/topic/workspaces/${workspaceId}/`
    if (!workspaceId || !topic.startsWith('/topic/') || topic.includes('*') || topic.includes('..')) return null
    if (topic.startsWith('/topic/workspaces/') && !topic.startsWith(prefix)) return null
    const suffix = topic.startsWith(prefix) ? topic.slice(prefix.length) : topic.slice('/topic/'.length)
    return suffix && !suffix.startsWith('workspaces/') ? prefix + suffix : null
  }
  const desired = () => new Set([...owners.values()].flatMap(topics => [...topics]))
  const remove = (topic: string) => {
    const subscription = live.get(topic); live.delete(topic)
    if (subscription && client?.connected) {
      try { subscription.unsubscribe() } catch { /* Socket may close during cleanup. */ }
    }
  }
  const reconcile = () => {
    const topics = desired()
    for (const topic of live.keys()) if (!topics.has(topic)) remove(topic)
    if (signal.aborted || !client?.connected) return
    for (const topic of topics) {
      if (live.has(topic)) continue
      const socketEpoch = epoch, ticket = { unsubscribe: () => {} }
      live.set(topic, ticket)
      try {
        const subscription = client.subscribe(topic, message => {
          if (signal.aborted || epoch !== socketEpoch || live.get(topic) !== ticket) return
          let data: unknown
          try { data = JSON.parse(message.body) } catch { data = message.body }
          receive(topic, data)
        })
        ticket.unsubscribe = () => subscription.unsubscribe()
      } catch { live.delete(topic); failed() }
    }
  }
  return {
    replace(owner: string, topics: string[]) {
      if (signal.aborted) return
      const normalized = new Set(topics.map(normalize).filter((topic): topic is string => !!topic))
      if (normalized.size) owners.set(owner, normalized); else owners.delete(owner)
      reconcile()
    },
    connect(next: TopicClient) {
      if (client === next) { reconcile(); return }
      epoch++
      for (const topic of live.keys()) remove(topic)
      client = next; reconcile()
    },
    disconnect() { epoch++; live.clear(); client = undefined },
    clear() { epoch++; owners.clear(); for (const topic of live.keys()) remove(topic); client = undefined },
  }
}
