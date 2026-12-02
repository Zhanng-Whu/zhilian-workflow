const test = require('node:test')
const assert = require('node:assert/strict')
const { createXhsStatusMonitor, xhsLoginPresentation } = require('../.test-build/features/nodes/xiaohongshuStatus.js')
const flush = () => new Promise(resolve => setImmediate(resolve))
const status = authStatus => ({ nodeId: 'a', provider: 'XIAOHONGSHU', authStatus })
function harness() {
  const signal = new AbortController(), events = new EventTarget(), finishes = [], values = [], errors = []
  const monitor = createXhsStatusMonitor({ signal: signal.signal, events, visibility: new EventTarget(), visible: () => true,
    read: () => new Promise((resolve, reject) => finishes.push({ resolve, reject })),
    apply: value => values.push(value), error: error => errors.push(error), settled: () => {} })
  return { monitor, signal, events, finishes, values, errors }
}
test('old status read cannot overwrite a completed login action; reconnect reads new state', async () => {
  const h = harness()
  await h.monitor.runAction(async () => status('QR_PENDING'))
  h.finishes[0].resolve(status('AUTHENTICATED')); await flush()
  assert.deepEqual(h.values.map(s => s.authStatus), ['QR_PENDING'])
  h.events.dispatchEvent(new Event('online')); h.finishes[1].resolve(status('AUTHENTICATED')); await flush()
  assert.deepEqual(h.values.map(s => s.authStatus), ['QR_PENDING', 'AUTHENTICATED']); h.monitor.stop()
})
test('old error cannot replace a new login result and concurrent actions are not replayed', async () => {
  const h = harness(); let finishAction, calls = 0
  const action = h.monitor.runAction(() => { calls++; return new Promise(resolve => { finishAction = resolve }) })
  await h.monitor.runAction(async () => { calls++; return status('EXPIRED') })
  h.finishes[0].reject(new Error('stale network failure')); await flush(); assert.equal(h.errors.length, 0)
  finishAction(status('AUTHENTICATED')); await action
  assert.equal(calls, 1); assert.equal(h.values[0].authStatus, 'AUTHENTICATED'); h.monitor.stop()
})
test('unmount and workspace abort discard late action replies', async () => {
  for (const close of [h => h.monitor.stop(), h => h.signal.abort()]) {
    const h = harness(); let finishAction
    const action = h.monitor.runAction(() => new Promise(resolve => { finishAction = resolve }))
    close(h); finishAction(status('AUTHENTICATED')); h.finishes[0].resolve(status('AUTHENTICATED'))
    await action; await flush(); assert.equal(h.values.length, 0); h.monitor.stop()
  }
})
test('events coalesce status reads and current errors recover on reconnect', async () => {
  const h = harness()
  for (let n = 0; n < 20; n++) h.events.dispatchEvent(new Event('coworker-node-activity'))
  assert.equal(h.finishes.length, 1)
  h.finishes[0].reject(new Error('offline')); await flush(); assert.equal(h.errors.length, 1)
  assert.equal(h.finishes.length, 2)
  h.finishes[1].resolve(status('AUTHENTICATED')); await flush()
  assert.equal(h.values.length, 1); h.monitor.stop()
})
test('unknown status requests connection recovery; confirmed expiry still requests login', () => {
  for (const s of [null, status('ERROR'), status('UNKNOWN')]) {
    assert.equal(xhsLoginPresentation(s).uncertain, true)
    assert.match(xhsLoginPresentation(s).detail, /暂时无需重新扫码/)
  }
  for (const s of ['QR_PENDING', 'EXPIRED', 'NOT_AUTHENTICATED']) assert.equal(xhsLoginPresentation(status(s)).uncertain, false)
  assert.match(xhsLoginPresentation(status('AUTHENTICATED'), 'offline').authenticatedLabel, /连接待恢复/)
  assert.match(xhsLoginPresentation({ ...status('AUTHENTICATED'), lastError: 'offline' }).authenticatedLabel, /连接待恢复/)
})
