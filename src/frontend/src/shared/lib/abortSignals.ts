/** Keep caller cancellation and organization revocation effective together. */
export function combineAbortSignals(first: AbortSignal, second: AbortSignal) {
  if (first === second) return { signal: first, dispose: () => {} }
  const controller = new AbortController()
  const dispose = () => { first.removeEventListener('abort', abort); second.removeEventListener('abort', abort) }
  const abort = () => { controller.abort(); dispose() }
  if (first.aborted || second.aborted) controller.abort()
  else { first.addEventListener('abort', abort, { once: true }); second.addEventListener('abort', abort, { once: true }) }
  return { signal: controller.signal, dispose }
}
