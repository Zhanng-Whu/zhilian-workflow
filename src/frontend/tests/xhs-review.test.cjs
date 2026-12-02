const test = require('node:test'), assert = require('node:assert/strict')
const { createXhsReviewMonitor, reviewAccessDenied } = require('../.test-build/features/nodes/xiaohongshuReview.js')
const flush = () => new Promise(resolve => setImmediate(resolve))
function fixture() {
  const scope = new AbortController(), events = new EventTarget(), visibility = new EventTarget()
  const publications=[], replies=[], values=[], errors=[]; let visible=true
  const read = target => signal => new Promise((resolve,reject) => target.push({signal,resolve,reject}))
  const monitor=createXhsReviewMonitor({publications:read(publications),replies:read(replies),apply:value=>values.push(value),error:error=>errors.push(error),loading:()=>{},signal:scope.signal,events,visibility,visible:()=>visible,interval:100})
  const complete=(index,title)=>{publications[index].resolve([title]);replies[index].resolve([title+' reply'])}
  return {scope,events,visibility,monitor,publications,replies,values,errors,complete,hide:()=>visible=false,show:()=>{visible=true;visibility.dispatchEvent(new Event('visibilitychange'))}}
}
test('slow review reads and refresh bursts remain one pair at a time and discard invalidated rows',async t=>{
  t.mock.timers.enable({apis:['setTimeout']});const h=fixture();await flush()
  t.mock.timers.tick(30000);await flush();assert.equal(h.publications.length,1);assert.equal(h.replies.length,1)
  const pending=Array.from({length:20},()=>h.monitor.refresh());h.complete(0,'obsolete');await flush()
  assert.deepEqual(h.values,[]);assert.equal(h.publications.length,2);assert.equal(h.replies.length,2)
  h.complete(1,'latest');await Promise.all(pending)
  assert.deepEqual(h.values,[{publications:['latest'],replies:['latest reply']}]);h.monitor.stop()
})
test('closing an account generation cancels both transports and ignores its late rows',async()=>{
  const old=fixture();await flush();old.monitor.stop()
  assert.ok(old.publications[0].signal.aborted);assert.ok(old.replies[0].signal.aborted)
  const current=fixture();await flush();current.complete(0,'new account');await flush()
  old.complete(0,'old account');await flush();assert.deepEqual(old.values,[])
  assert.deepEqual(current.values,[{publications:['new account'],replies:['new account reply']}]);current.monitor.stop()
})
test('organization abort cancels reads and queued manual refreshes',async()=>{
  const h=fixture();const pending=h.monitor.refresh();const rejected=assert.rejects(pending,{code:'ERR_CANCELED'});await flush()
  h.scope.abort();await rejected;assert.ok(h.publications[0].signal.aborted);assert.ok(h.replies[0].signal.aborted)
  h.complete(0,'old organization');h.events.dispatchEvent(new Event('online'));await flush()
  assert.deepEqual(h.values,[]);assert.equal(h.publications.length,1);h.monitor.stop()
})
test('a failed list cancels its sibling, publishes no partial pair and retries after backoff',async t=>{
  t.mock.timers.enable({apis:['setTimeout']});const h=fixture();await flush()
  h.publications[0].reject({response:{status:503}});await flush()
  assert.ok(h.replies[0].signal.aborted);assert.equal(h.errors.length,1);assert.deepEqual(h.values,[])
  h.replies[0].resolve(['late partial']);await flush();assert.deepEqual(h.values,[])
  t.mock.timers.tick(99);await flush();assert.equal(h.publications.length,1)
  t.mock.timers.tick(1);await flush();h.complete(1,'recovered');await flush();assert.equal(h.values.length,1);h.monitor.stop()
})
test('hidden review pauses polling and visibility return repairs missed changes',async t=>{
  t.mock.timers.enable({apis:['setTimeout']});const h=fixture();await flush();h.complete(0,'initial');await flush()
  h.hide();t.mock.timers.tick(10000);h.events.dispatchEvent(new Event('online'));await flush();assert.equal(h.publications.length,1)
  h.show();await flush();assert.equal(h.publications.length,2);h.complete(1,'current');await flush();h.monitor.stop()
})
test('permission loss stops polling and explicit retry can restore review',async t=>{
  t.mock.timers.enable({apis:['setTimeout']});const h=fixture();await flush()
  h.publications[0].reject({response:{status:403}});await flush();t.mock.timers.tick(30000);await flush()
  assert.equal(h.publications.length,1);assert.equal(reviewAccessDenied(h.errors[0]),true)
  assert.equal(reviewAccessDenied({response:{status:503}}),false)
  const recovery=h.monitor.refresh();await flush();h.complete(1,'authorized');await recovery;h.monitor.stop()
})
