import type { ActiveEdgeState } from './canvasTypes'
export const MESSAGE_ACTIVITY_MS = 2800
export function recordEdgeActivity(previous: ActiveEdgeState | undefined, messageType: string, hasFiles: boolean, now: number): ActiveEdgeState {
  return { messageType, hasFiles, expiry: now + MESSAGE_ACTIVITY_MS, burst: Math.min(6, (previous && previous.expiry > now ? previous.burst : 0) + 1) }
}
export function resolveEdgeActivity(forward: ActiveEdgeState | undefined, reverse: ActiveEdgeState | undefined, now: number) {
  const fwd = forward && forward.expiry > now ? forward : undefined
  const rev = reverse && reverse.expiry > now ? reverse : undefined
  const isReverse = !!rev && (!fwd || rev.expiry > fwd.expiry)
  return { activity: isReverse ? rev : fwd, isReverse }
}
