const test = require('node:test')
const assert = require('node:assert/strict')
const { createTopicSubscriptions } = require('../.test-build/shared/lib/topicSubscriptions.js')
const topic = name => `/topic/workspaces/org-a/${name}`
function socket() {
  const records = []; let failTopic
  return { connected: true, records, fail: t => { failTopic = t },
    subscribe(t, callback) {
      if (t === failTopic) throw Error('connection closed')
      const record = { topic: t, callback, released: 0 }; records.push(record)
      return { unsubscribe() { record.released++ } }
    }, active() { return records.filter(r => !r.released).map(r => r.topic).sort() } }
}
function fixture() {
  const abort = new AbortController(), received = [], errors = []
  const manager = createTopicSubscriptions('org-a', abort.signal, (t, data) => received.push([t, data]), () => errors.push('failed'))
  return { abort, received, errors, manager }
}

test('topology refresh diffs subscriptions and releases deleted nodes without duplicating retained nodes', () => {
  const { manager } = fixture(), client = socket()
  manager.replace('nodes', ['/topic/nodes/a/status', '/topic/nodes/b/status']); manager.connect(client)
  for (let i = 0; i < 100; i++) manager.replace('nodes', ['/topic/nodes/b/status', '/topic/nodes/a/status'])
  assert.equal(client.records.length, 2)
  manager.replace('nodes', ['/topic/nodes/b/status', '/topic/nodes/c/status'])
  assert.deepEqual(client.active(), [topic('nodes/b/status'), topic('nodes/c/status')])
  assert.equal(client.records[0].released, 1); assert.equal(client.records[1].released, 0)
  manager.clear(); assert.deepEqual(client.active(), [])
})

test('shared consumers keep a topic until the last owner leaves and repeated cleanup is safe', () => {
  const { manager } = fixture(), client = socket(); manager.connect(client)
  manager.replace('first', ['/topic/board']); manager.replace('second', [topic('board')])
  assert.equal(client.records.length, 1)
  manager.replace('first', []); assert.deepEqual(client.active(), [topic('board')])
  manager.replace('second', []); manager.replace('second', []); assert.equal(client.records[0].released, 1)
})

test('reconnect restores only current owners and rejects callbacks from an old socket', () => {
  const { manager, received } = fixture(), first = socket(), next = socket()
  manager.replace('nodes', ['/topic/nodes/a/status']); manager.connect(first)
  first.connected = false; manager.disconnect(); manager.replace('nodes', ['/topic/nodes/b/status'])
  manager.connect(next); manager.connect(next)
  assert.deepEqual(next.active(), [topic('nodes/b/status')]); assert.equal(next.records.length, 1)
  first.records[0].callback({ body: 'old private event' }); next.records[0].callback({ body: '{"status":"IDLE"}' })
  assert.deepEqual(received, [[topic('nodes/b/status'), { status: 'IDLE' }]])
})

test('late delivery after unsubscribe cannot reach a newly subscribed owner of the same topic', () => {
  const { manager, received } = fixture(), client = socket(); manager.connect(client)
  manager.replace('panel', ['/topic/board']); const old = client.records[0]
  manager.replace('panel', []); manager.replace('panel', ['/topic/board'])
  old.callback({ body: 'stale' }); client.records[1].callback({ body: 'current' })
  assert.deepEqual(received, [[topic('board'), 'current']])
})

test('workspace abort stops delivery and cleanup removes every live subscription', () => {
  const { manager, received, abort } = fixture(), client = socket(); manager.connect(client)
  manager.replace('panel', ['/topic/board']); abort.abort()
  client.records[0].callback({ body: 'private' }); manager.replace('late', ['/topic/permissions'])
  manager.clear(); assert.deepEqual(received, []); assert.deepEqual(client.active(), []); assert.equal(client.records.length, 1)
})

test('invalid and foreign organization destinations never reach the socket', () => {
  const { manager } = fixture(), client = socket(); manager.connect(client)
  manager.replace('panel', ['/topic/workspaces/org-b/board', '/topic/workspaces/org-a2/board', '/queue/private', '/topic/*', '/topic/../board', '/topic/', '/topic/workspaces/org-a/', '/topic/workspaces/org-a/board'])
  assert.deepEqual(client.active(), [topic('board')])
})

test('a failed subscribe is retried without duplicating healthy topics', () => {
  const { manager, errors } = fixture(), client = socket(); manager.connect(client); client.fail(topic('permissions'))
  manager.replace('base', ['/topic/board', '/topic/permissions']); assert.equal(errors.length, 1)
  client.fail(undefined); manager.replace('base', ['/topic/board', '/topic/permissions'])
  assert.deepEqual(client.active(), [topic('board'), topic('permissions')]); assert.equal(client.records.length, 2)
})

test('completed generation requests stay bounded and are not replayed on reconnect', () => {
  const { manager } = fixture(), client = socket(); manager.connect(client); manager.replace('board', ['/topic/board'])
  for (let i = 0; i < 200; i++) {
    manager.replace(`generation:${i}`, [`/topic/canvas/generation/${i}`])
    assert.equal(client.active().length, 2)
    manager.replace(`generation:${i}`, [])
  }
  assert.deepEqual(client.active(), [topic('board')])
  client.connected = false; manager.disconnect(); const next = socket(); manager.connect(next)
  assert.deepEqual(next.active(), [topic('board')])
})
