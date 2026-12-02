const test=require('node:test'),assert=require('node:assert/strict')
const {createSharedReads}=require('../.test-build/shared/lib/sharedReads.js')
const {combineAbortSignals}=require('../.test-build/shared/lib/abortSignals.js')
const flush=()=>new Promise(r=>setImmediate(r))
test('one shared consumer can leave without cancelling the other consumer',async()=>{
 const pool=createSharedReads(),a=new AbortController(),b=new AbortController();let signal,finish,calls=0
 const fetcher=s=>{calls++;signal=s;return new Promise(r=>finish=r)}
 const first=pool.read('org:node:query',a.signal,fetcher),second=pool.read('org:node:query',b.signal,fetcher)
 const rejected=assert.rejects(first,{code:'ERR_CANCELED'});await flush();a.abort();await rejected
 assert.equal(calls,1);assert.equal(signal.aborted,false);finish('data');assert.equal(await second,'data')
})
test('last consumer leaving aborts the transport and a reopened query starts independently',async()=>{
 const pool=createSharedReads(),a=new AbortController(),b=new AbortController(),signals=[],finishes=[]
 const fetcher=s=>{signals.push(s);return new Promise(r=>finishes.push(r))}
 const first=pool.read('same',a.signal,fetcher),rejected=assert.rejects(first,{code:'ERR_CANCELED'});await flush();a.abort();await rejected
 assert.equal(signals[0].aborted,true)
 const second=pool.read('same',b.signal,fetcher);await flush();finishes[0]('stale');await flush()
 const third=pool.read('same',new AbortController().signal,fetcher);await flush();assert.equal(signals.length,2)
 finishes[1]('fresh');assert.deepEqual(await Promise.all([second,third]),['fresh','fresh'])
})
test('clearing one node aborts its consumers but preserves another node in the same organization',async()=>{
 const pool=createSharedReads(),signals={};let finishB
 const a=pool.read('org:node-a:read',new AbortController().signal,s=>{signals.a=s;return new Promise(()=>{})})
 const b=pool.read('org:node-b:read',new AbortController().signal,s=>{signals.b=s;return new Promise(r=>finishB=r)})
 const rejected=assert.rejects(a,{code:'ERR_CANCELED'});await flush();pool.clear('org:node-a:');await rejected
 assert.equal(signals.a.aborted,true);assert.equal(signals.b.aborted,false);finishB('node-b');assert.equal(await b,'node-b')
})
test('cancel before dispatch avoids any transport; rejected reads can be retried',async()=>{
 const pool=createSharedReads(),controller=new AbortController();let calls=0
 const pending=pool.read('a',controller.signal,async()=>{calls++;return 'unexpected'}),rejected=assert.rejects(pending,{code:'ERR_CANCELED'})
 controller.abort();await rejected;await flush();assert.equal(calls,0)
 await assert.rejects(pool.read('a',new AbortController().signal,async()=>{throw Error('network')}),/network/)
 assert.equal(await pool.read('a',new AbortController().signal,async()=> 'retry'),'retry')
})
test('ordinary and explicit remote refresh calls never swallow one another',async()=>{
 const pool=createSharedReads(),signals=[],finishes=[]
 const fetcher=s=>{signals.push(s);return new Promise(r=>finishes.push(r))}
 const a=pool.read('node:query:read',new AbortController().signal,fetcher),b=pool.read('node:query:refresh',new AbortController().signal,fetcher);await flush()
 assert.equal(signals.length,2);finishes.forEach((f,i)=>f(i));assert.deepEqual(await Promise.all([a,b]),[0,1])
})
test('caller cancellation and organization revocation independently abort combined signals',()=>{
 for(const source of ['caller','organization']){
  const caller=new AbortController(),organization=new AbortController(),combined=combineAbortSignals(caller.signal,organization.signal)
  ;({caller,organization})[source].abort();assert.equal(combined.signal.aborted,true);combined.dispose()
 }
 const stopped=new AbortController();stopped.abort();assert.equal(combineAbortSignals(stopped.signal,new AbortController().signal).signal.aborted,true)
})
test('completed request cleanup removes both cancellation listeners',()=>{
 const first=new AbortController(),second=new AbortController(),combined=combineAbortSignals(first.signal,second.signal)
 combined.dispose();first.abort();second.abort();assert.equal(combined.signal.aborted,false)
})
