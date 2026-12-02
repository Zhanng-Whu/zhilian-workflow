const test = require('node:test')
const assert = require('node:assert/strict')
const { createXhsReadLoop, bindXhsReadWakeups, retryableXhsReadError } = require('../.test-build/features/nodes/xiaohongshuReadLoop.js')
const flush = () => new Promise(resolve => setImmediate(resolve))

test('completion event arriving during an old read fetches fresh data immediately', async () => {
  let finish; let calls = 0; let content = 'old'
  const loop = createXhsReadLoop(async () => {
    calls++
    if (calls === 1) return new Promise(resolve => { finish = resolve })
    content = 'fresh'; return false
  }, () => true)
  loop.request(); loop.request(); loop.request()
  assert.equal(calls, 1)
  finish(false); await flush()
  assert.equal(calls, 2); assert.equal(content, 'fresh'); loop.stop()
})
test('hidden panels make no requests and preserve explicit refresh until visible', async () => {
  let visible = false; const calls = []
  const loop = createXhsReadLoop(async force => { calls.push(force); return false }, () => visible)
  loop.request(true); loop.request(); await flush(); assert.deepEqual(calls, [])
  visible = true; loop.request(); await flush(); assert.deepEqual(calls, [true]); loop.stop()
})
test('switching away cancels queued events after an in-flight request', async () => {
  let finish; let calls = 0
  const loop = createXhsReadLoop(() => { calls++; return new Promise(resolve => { finish = resolve }) }, () => true)
  loop.request(); loop.request(); loop.stop(); finish(true); await flush()
  assert.equal(calls, 1)
})

test('network retries back off, never replay forced refresh, and reset after a successful read', async t => {
  const scheduled = []; const calls = []; const results = ['retry', 'retry', true, false]
  t.mock.method(global, 'setTimeout', (callback, delay) => { const task = { callback, delay }; scheduled.push(task); return task })
  t.mock.method(global, 'clearTimeout', () => {})
  const loop = createXhsReadLoop(async force => { calls.push(force); return results.shift() }, () => true)
  loop.request(true); await flush()
  assert.equal(scheduled[0].delay, 2500)
  scheduled[0].callback(); await flush(); assert.equal(scheduled[1].delay, 5000)
  scheduled[1].callback(); await flush(); assert.equal(scheduled[2].delay, 2500)
  scheduled[2].callback(); await flush()
  assert.deepEqual(calls, [true, false, false, false]); assert.equal(scheduled.length, 3); loop.stop()
})

test('reconnect catches missed updates, respects visibility and removes old-scope listeners', async () => {
  const events = new EventTarget(), visibility = new EventTarget(); let visible = true; let calls = 0
  const loop = createXhsReadLoop(async () => { calls++; return false }, () => visible)
  const unbind = bindXhsReadWakeups(events, visibility, 'node-a', () => loop.request(), () => visible)
  events.dispatchEvent(new Event('coworker-realtime-connected')); await flush(); assert.equal(calls, 1)
  events.dispatchEvent(Object.assign(new Event('coworker-xhs-sync'), { detail: { nodeId: 'node-b' } })); await flush(); assert.equal(calls, 1)
  visible = false; events.dispatchEvent(new Event('online')); await flush(); assert.equal(calls, 1)
  visible = true; visibility.dispatchEvent(new Event('visibilitychange')); await flush(); assert.equal(calls, 2)
  unbind(); loop.stop(); events.dispatchEvent(new Event('coworker-realtime-connected')); events.dispatchEvent(new Event('online'))
  events.dispatchEvent(Object.assign(new Event('coworker-xhs-sync'), { detail: { nodeId: 'node-a' } })); await flush(); assert.equal(calls, 2)
})

test('authorization, cancellation and invalid input stop retries while transport failures recover', () => {
  for (const status of [400, 401, 403, 404, 409, 422]) assert.equal(retryableXhsReadError({ response: { status } }), false)
  for (const status of [408, 429, 500, 502, 503, 504]) assert.equal(retryableXhsReadError({ response: { status } }), true)
  assert.equal(retryableXhsReadError({ code: 'ERR_NETWORK' }), true)
  assert.equal(retryableXhsReadError({ code: 'ERR_CANCELED' }), false)
})

test('query-specific events cannot fan out from comments to note, search, or another account', () => {
 const events=new EventTarget(), visibility=new EventTarget(), calls={search:0,note:0,comments:0}
 const off=[]
 for(const [name,cacheType,jobId] of [['search','SEARCH','search-a'],['note','NOTE_DETAIL','note-a'],['comments','NOTE_COMMENTS','comments-a']]) {
  off.push(bindXhsReadWakeups(events,visibility,'node-a',()=>calls[name]++,()=>true,()=>({cacheType,jobId,connectionId:'connection-a',accountGeneration:1})))
 }
 const emit=detail=>events.dispatchEvent(Object.assign(new Event('coworker-xhs-sync'),{detail:{nodeId:'node-a',connectionId:'connection-a',accountGeneration:1,...detail}}))
 for(let n=0;n<20;n++)emit({cacheType:'NOTE_COMMENTS',jobId:'comments-a'})
 assert.deepEqual(calls,{search:0,note:0,comments:20})
 emit({cacheType:'SEARCH',jobId:'search-b'});emit({cacheType:'SEARCH',jobId:'search-a',connectionId:'connection-b'});emit({cacheType:'SEARCH',jobId:'search-a',accountGeneration:2})
 assert.deepEqual(calls,{search:0,note:0,comments:20})
 emit({cacheType:'SEARCH',jobId:'search-a'});assert.equal(calls.search,1)
 off.forEach(stop=>stop())
})

test('new queries and older event formats remain refreshable before all server identifiers are known', () => {
 const { matchesXhsSync }=require('../.test-build/features/nodes/xiaohongshuReadLoop.js')
 assert.equal(matchesXhsSync({cacheType:'SEARCH',jobId:'new'}, {cacheType:'SEARCH'}),true)
 assert.equal(matchesXhsSync({}, {cacheType:'SEARCH',jobId:'known'}),true)
 assert.equal(matchesXhsSync({cacheType:'PROFILE'}, {cacheType:'SEARCH'}),false)
 assert.equal(matchesXhsSync({accountGeneration:0}, {accountGeneration:1}),false)
})

test('reconnection still invalidates every active query even when its own completion event was lost',async()=>{
 const events=new EventTarget(),visibility=new EventTarget();let count=0
 const unbind=bindXhsReadWakeups(events,visibility,'node-a',()=>count++,()=>true,()=>({cacheType:'SEARCH',jobId:'search-a'}))
 events.dispatchEvent(new Event('coworker-realtime-connected'));events.dispatchEvent(new Event('online'))
 assert.equal(count,2);unbind();events.dispatchEvent(new Event('online'));assert.equal(count,2)
})
