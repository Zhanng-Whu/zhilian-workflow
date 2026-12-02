const test = require('node:test'), assert = require('node:assert/strict')
const { createSnapshotRefresh } = require('../.test-build/shared/lib/snapshotRefresh.js')
const flush = () => new Promise(resolve => setImmediate(resolve))
function fixture(read) {
 const controller=new AbortController(), events=new EventTarget(), visibility=new EventTarget(), values=[],errors=[];let visible=true
 const reader=createSnapshotRefresh({read,apply:v=>values.push(v),error:e=>errors.push(e),signal:controller.signal,events,eventNames:['board','online'],visibility,visible:()=>visible,interval:100})
 return {reader,controller,events,visibility,values,errors,hide:()=>visible=false,show:()=>{visible=true;visibility.dispatchEvent(new Event('visibilitychange'))}}
}
test('slow board read plus burst has one follow-up and post-mutation caller waits for fresh read',async()=>{
 const finishes=[];let calls=0,active=0,maximum=0
 const h=fixture(()=>{calls++;active++;maximum=Math.max(maximum,active);return new Promise(resolve=>finishes.push(v=>{active--;resolve(v)}))});await flush()
 for(let i=0;i<50;i++)h.events.dispatchEvent(new Event('board'))
 let done=false;const afterMutation=h.reader.refresh().then(v=>{done=true;return v})
 assert.equal(calls,1);finishes[0]({revision:1});await flush();assert.equal(done,false);assert.equal(calls,2);assert.deepEqual(h.values,[])
 finishes[1]({revision:2});assert.deepEqual(await afterMutation,{revision:2});assert.equal(maximum,1);h.reader.stop()
})
test('late running snapshot cannot replace stopped state after notification, including waiting callers',async()=>{
 const finishes=[];const h=fixture(()=>new Promise(resolve=>finishes.push(resolve)));await flush()
 finishes[0]({revision:7,status:'IDLE'});await flush()
 let settled=false;const older=h.reader.refresh().then(v=>{settled=true;return v});await flush()
 h.events.dispatchEvent(new Event('board'))
 finishes[1]({revision:7,status:'PROCESSING'});await flush()
 assert.equal(settled,false);assert.deepEqual(h.values,[{revision:7,status:'IDLE'}])
 finishes[2]({revision:7,status:'IDLE'});assert.deepEqual(await older,{revision:7,status:'IDLE'});h.reader.stop()
})
test('stale successful read cannot hide a follow-up permission denial',async()=>{
 const finishes=[];const h=fixture(()=>new Promise((resolve,reject)=>finishes.push({resolve,reject})))
 const old=h.reader.refresh();const oldRejected=assert.rejects(old,e=>e.response?.status===403);await flush()
 const next=h.reader.refresh();const nextRejected=assert.rejects(next,e=>e.response?.status===403)
 finishes[0].resolve({privateData:'old'});await flush();assert.deepEqual(h.values,[])
 finishes[1].reject({response:{status:403}});await Promise.all([oldRejected,nextRejected]);assert.equal(h.errors.length,1);h.reader.stop()
})
test('abort rejects callers carried forward from an invalidated read',async()=>{
 const finishes=[];const h=fixture(()=>new Promise(resolve=>finishes.push(resolve)))
 const first=h.reader.refresh();const rejected=assert.rejects(first,{code:'ERR_CANCELED'});await flush()
 h.events.dispatchEvent(new Event('board'));finishes[0]('stale');await flush();h.controller.abort();await rejected
 finishes[1]('late');await flush();assert.deepEqual(h.values,[])
})
test('continuous notification bursts coalesce to one serial read and publish only the settled result',async()=>{
 const finishes=[];let active=0,maximum=0
 const h=fixture(()=>{active++;maximum=Math.max(maximum,active);return new Promise(resolve=>finishes.push(v=>{active--;resolve(v)}))})
 const caller=h.reader.refresh();await flush()
 for(let round=0;round<4;round++){
  for(let i=0;i<1000;i++)h.events.dispatchEvent(new Event('board'))
  finishes[round]('outdated-'+round);await flush();assert.equal(finishes.length,round+2);assert.deepEqual(h.values,[])
 }
 finishes[4]('settled');assert.equal(await caller,'settled');assert.deepEqual(h.values,['settled']);assert.equal(maximum,1);h.reader.stop()
})
test('same-turn triggers share a single read rather than create redundant immediate requests',async()=>{
 let calls=0;const h=fixture(async()=>++calls)
 const one=h.reader.refresh(),two=h.reader.refresh();h.events.dispatchEvent(new Event('board'))
 assert.deepEqual(await Promise.all([one,two]),[1,1]);assert.equal(calls,1);h.reader.stop()
})
test('permission denial does not poll or replay pending invalidations, explicit retry can recover',async t=>{
 t.mock.timers.enable({apis:['setTimeout']})
 let reject, calls=0,denied=true
 const h=fixture(()=>{calls++;return denied?new Promise((_,r)=>reject=r):Promise.resolve('recovered')});await flush()
 h.events.dispatchEvent(new Event('board'));const queued=h.reader.refresh();const rejection=assert.rejects(queued,e=>e.response.status===403)
 reject({response:{status:403}});await rejection;await flush();t.mock.timers.tick(30000);await flush();assert.equal(calls,1);assert.equal(h.errors.length,1)
 denied=false;assert.equal(await h.reader.refresh(),'recovered');h.reader.stop()
})
test('hidden board pauses polling and restores the latest state when visible',async t=>{
 t.mock.timers.enable({apis:['setTimeout']});let calls=0
 const h=fixture(async()=>++calls);await flush();h.hide();t.mock.timers.tick(1000);await flush()
 h.events.dispatchEvent(new Event('board'));await flush();assert.equal(calls,1)
 h.show();await flush();assert.equal(calls,2);h.reader.stop()
})
test('unmount cancels current and queued waiters and ignores late success and wakeups',async()=>{
 let finish,calls=0;const h=fixture(()=>{calls++;return new Promise(r=>finish=r)})
 const current=h.reader.refresh();const rejected=assert.rejects(current,{code:'ERR_CANCELED'});await flush()
 const queued=h.reader.refresh();const queuedRejected=assert.rejects(queued,{code:'ERR_CANCELED'})
 h.reader.stop();await Promise.all([rejected,queuedRejected]);finish('old workspace');await flush()
 h.events.dispatchEvent(new Event('online'));await flush();assert.deepEqual(h.values,[]);assert.equal(calls,1)
 await assert.rejects(h.reader.refresh(),{code:'ERR_CANCELED'})
})
test('organization abort suppresses late errors and retries',async t=>{
 t.mock.timers.enable({apis:['setTimeout']});let reject,calls=0
 const h=fixture(()=>{calls++;return new Promise((_,r)=>reject=r)});await flush();h.controller.abort();reject(Error('offline'));await flush()
 t.mock.timers.tick(30000);await flush();assert.equal(calls,1);assert.deepEqual(h.errors,[])
})
test('transient failures back off instead of overlapping and recover without clearing prior content',async t=>{
 t.mock.timers.enable({apis:['setTimeout']});let calls=0
 const h=fixture(async()=>{calls++;if(calls===2||calls===3)throw Error('offline');return calls});await flush()
 t.mock.timers.tick(100);await flush();assert.equal(calls,2);assert.deepEqual(h.values,[1])
 t.mock.timers.tick(100);await flush();assert.equal(calls,3)
 t.mock.timers.tick(199);await flush();assert.equal(calls,3)
 t.mock.timers.tick(1);await flush();assert.equal(calls,4);assert.deepEqual(h.values,[1,4]);h.reader.stop()
})
