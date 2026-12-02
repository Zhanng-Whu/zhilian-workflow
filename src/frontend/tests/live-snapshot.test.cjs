const test = require('node:test')
const assert = require('node:assert/strict')
const { createLiveSnapshot } = require('../.test-build/shared/lib/liveSnapshot.js')
const flush = () => new Promise(resolve => setImmediate(resolve))

function harness(read) {
  const controller = new AbortController(), events = new EventTarget(), visibility = new EventTarget()
  const values = [], errors = []; let visible = true
  const stop = createLiveSnapshot({ read, apply: value => values.push(value), error: error => errors.push(error), signal: controller.signal,
    events, visibility, visible: () => visible })
  return { controller, events, visibility, values, errors, stop, hide: () => { visible = false }, show: () => { visible = true } }
}

test('message burst during a slow read produces one follow-up with no overlapping requests', async () => {
  const finishes = []; let calls = 0
  const h = harness(() => { calls++; return new Promise(resolve => finishes.push(resolve)) })
  for (let n = 0; n < 20; n++) h.events.dispatchEvent(new Event('coworker-node-activity'))
  assert.equal(calls, 1)
  finishes[0](['old']); await flush(); assert.equal(calls, 2)
  finishes[1](['new']); await flush(); assert.deepEqual(h.values, [['old'], ['new']]); h.stop()
})

test('workspace change rejects old results and removes realtime wakeups', async () => {
  let finish; let calls = 0
  const h = harness(() => { calls++; return new Promise(resolve => { finish = resolve }) })
  h.controller.abort(); finish(['other-workspace-private-message']); await flush()
  h.events.dispatchEvent(new Event('coworker-realtime-connected')); await flush()
  assert.deepEqual(h.values, []); assert.equal(calls, 1); h.stop()
})

test('visibility pauses message reads and reconnect resumes after an HTTP outage', async () => {
  let calls = 0
  const h = harness(async () => { calls++; if (calls === 1) throw { code: 'ERR_NETWORK' }; return ['recovered'] })
  await flush(); assert.equal(h.errors.length, 1)
  h.hide(); h.events.dispatchEvent(new Event('coworker-realtime-connected')); await flush(); assert.equal(calls, 1)
  h.show(); h.visibility.dispatchEvent(new Event('visibilitychange')); await flush()
  assert.deepEqual(h.values, [['recovered']]); h.stop()
})

test('closing a node suppresses its late reply without aborting the organization session', async () => {
  let finish; let calls = 0
  const h = harness(() => { calls++; return new Promise(resolve => { finish = resolve }) })
  h.stop(); finish(['closed-node-message']); await flush()
  h.events.dispatchEvent(new Event('coworker-node-activity')); await flush()
  assert.equal(h.controller.signal.aborted, false)
  assert.deepEqual(h.values, []); assert.equal(calls, 1)
})

test('closing a node suppresses a late error and cannot restart its poller', async () => {
  let fail; let calls = 0
  const h = harness(() => { calls++; return new Promise((_, reject) => { fail = reject }) })
  h.stop(); fail({code: 'ERR_NETWORK'}); await flush()
  h.events.dispatchEvent(new Event('online')); await flush()
  assert.deepEqual(h.errors, []); assert.equal(calls, 1)
})

test('node-scoped readers ignore other-node activity but recover on reconnect and global refresh', async () => {
  const events = new EventTarget(), visibility = new EventTarget(), scope = new AbortController()
  let reads = 0
  const stop = createLiveSnapshot({ read: async () => ++reads, apply: () => {}, error: () => {}, signal: scope.signal,
    events, visibility, visible: () => true, nodeId: 'a', activityEvents: ['coworker-node-activity', 'coworker-node-state'] })
  await flush()
  const activity = (name, ids) => events.dispatchEvent(Object.assign(new Event(name), { detail: { nodeIds: ids } }))
  activity('coworker-node-activity', ['b']); activity('coworker-node-state', ['b']); await flush(); assert.equal(reads, 1)
  activity('coworker-node-state', ['a']); await flush(); assert.equal(reads, 2)
  events.dispatchEvent(new Event('coworker-realtime-connected')); await flush(); assert.equal(reads, 3)
  events.dispatchEvent(new Event('coworker-node-activity')); await flush(); assert.equal(reads, 4)
  stop(); activity('coworker-node-state', ['a']); await flush(); assert.equal(reads, 4)
})

test('closing a reader aborts its own HTTP request without cancelling a peer or the organization', async () => {
  const scope = new AbortController(), events = new EventTarget(), visibility = new EventTarget(), values = []
  const signals = [], finishes = []
  const make = () => createLiveSnapshot({ read: signal => { signals.push(signal); return new Promise(resolve => finishes.push(resolve)) },
    apply: value => values.push(value), error: () => {}, signal: scope.signal, events, visibility, visible: () => true })
  const a = make(), b = make()
  a(); assert.equal(signals[0].aborted, true); assert.equal(signals[1].aborted, false); assert.equal(scope.signal.aborted, false)
  finishes[0]('closed'); finishes[1]('peer'); await flush(); assert.deepEqual(values, ['peer'])
  scope.abort(); assert.equal(signals[1].aborted, true); b()
})

test('task status bursts serialize one follow-up without overlapping requests', async () => {
  const scope = new AbortController(), events = new EventTarget(), visibility = new EventTarget(), values = [], finishes = []
  let concurrent = 0, maxConcurrent = 0
  const stop = createLiveSnapshot({
    read: () => { concurrent++; maxConcurrent = Math.max(maxConcurrent, concurrent); return new Promise(resolve => finishes.push(value => { concurrent--; resolve(value) })) },
    apply: value => values.push(value), error: () => {}, signal: scope.signal, events, visibility, visible: () => true,
    nodeId: 'a', activityEvents: ['coworker-node-state'] })
  for (let i = 0; i < 15; i++) events.dispatchEvent(Object.assign(new Event('coworker-node-state'), { detail: { nodeIds: ['a'] } }))
  assert.equal(finishes.length, 1); finishes[0]('old'); await flush(); assert.equal(finishes.length, 2)
  finishes[1]('stopped'); await flush(); assert.equal(maxConcurrent, 1); assert.deepEqual(values, ['old', 'stopped']); stop()
})
