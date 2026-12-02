const test = require('node:test')
const assert = require('node:assert/strict')
const stored = new Map()
global.localStorage = { getItem: k => stored.get(k) ?? null, setItem: (k,v) => stored.set(k,v), removeItem: k => stored.delete(k) }
global.window = new EventTarget()
const { api, nodeApi, canvasApi, setAuthToken } = require('../.test-build/shared/api/client.js')
const { setRequestScope } = require('../.test-build/shared/api/scope.js')
const { boardApi, boardRevision, rememberBoard } = require('../.test-build/features/canvas/boardApi.js')
function snapshot(workspaceId, revision) { return { workspaceId, revision, layout: { groups:[], memberships:{}, edgeHandles:{} }, nodes:[],edges:[],capabilities:[] } }
function response(config,data,headers={}) { return {config,data,headers,status:200,statusText:'OK'} }
test('topology writes fail closed before loading a board, and never reuse another organization revision', async () => {
 setAuthToken('session'); setRequestScope('account','org-a')
 let calls=0; api.defaults.adapter=config=>{calls++;return Promise.resolve(response(config,{}))}
 await assert.rejects(nodeApi.update('one',{name:'unsafe'}),/加载组织面板/)
 assert.equal(calls,0)
 rememberBoard(snapshot('org-a',4)); assert.equal(boardRevision(),4)
 setRequestScope('account','org-b'); assert.equal(boardRevision(),undefined)
 await assert.rejects(nodeApi.delete('one'),/加载组织面板/)
 assert.equal(calls,0)
})
test('an old form keeps its editing revision even when realtime has delivered a newer board', async () => {
 setRequestScope('account','org-a'); rememberBoard(snapshot('org-a',8))
 const editingRevision=boardRevision()
 rememberBoard(snapshot('org-a',9))
 api.defaults.adapter=config=>{ assert.equal(config.headers['If-Match'],'"8"'); return Promise.reject({config,response:{status:409,data:{error:'conflict'}}}) }
 await assert.rejects(nodeApi.update('one',{name:'old form'},editingRevision),e=>e.response.status===409)
 assert.equal(boardRevision(),9)
})
test('mutation ETags advance revisions and delayed snapshots cannot regress them', async () => {
 api.defaults.adapter=config=>{ assert.equal(config.headers['If-Match'],'"9"'); return Promise.resolve(response(config,{id:'one'},{etag:'"10"'})) }
 await nodeApi.update('one',{name:'fresh'})
 assert.equal(boardRevision(),10)
 rememberBoard(snapshot('org-a',8)); assert.equal(boardRevision(),10)
})
test('shared layout submits one captured revision with positions, and reconnect reads never replay local state', async () => {
 const layout={groups:[{id:'empty',label:'空部门',position:{x:10,y:20},width:320,height:240}],memberships:{},edgeHandles:{}}
 const positions={one:{x:30,y:40}}
 const methods=[]
 api.defaults.adapter=config=>{methods.push(config.method);if(config.method==='put') {assert.deepEqual(JSON.parse(config.data),{expectedRevision:10,layout,nodePositions:positions})};return Promise.resolve(response(config,snapshot('org-a',11)))}
 await boardApi.save(10,layout,positions)
 await boardApi.get(); await boardApi.get()
 assert.deepEqual(methods,['put','get','get'])
})

test('AI apply preserves the planning revision and does not substitute a fresh board version', async () => {
 setRequestScope('account','org-a'); rememberBoard(snapshot('org-a',20))
 const plan={operations:[{type:'update_node',nodeId:'one',name:'from old plan'}],expectedRevision:18}
 api.defaults.adapter=config=>{assert.equal(config.headers['If-Match'],'"18"');return Promise.reject({config,response:{status:409,data:{error:'Conflict'}}})}
 await assert.rejects(canvasApi.apply(plan),error=>error.response.status===409 && error.response.data.error.includes('未保存'))
 assert.equal(boardRevision(),20)
})

test('denied reads cannot recursively invalidate the board; failed topology writes still refresh', async () => {
 setRequestScope('account','org-reads');rememberBoard(snapshot('org-reads',1))
 let wakes=0;const wake=()=>wakes++;window.addEventListener('coworker-board-refresh',wake)
 api.defaults.adapter=config=>Promise.reject({config,response:{status:403,data:{error:'denied'}}})
 await assert.rejects(boardApi.get(),e=>e.response.status===403)
 await assert.rejects(api.get('/messages/page'),e=>e.response.status===403)
 assert.equal(wakes,0)
 await assert.rejects(nodeApi.update('one',{name:'denied'}),e=>e.response.status===403)
 assert.equal(wakes,1)
 window.removeEventListener('coworker-board-refresh',wake)
})

test('board reads have a finite timeout so a stalled request cannot hold the refresh queue forever',async()=>{
 api.defaults.adapter=config=>{assert.equal(config.timeout,15000);return Promise.resolve(response(config,snapshot('org-reads',2)))}
 await boardApi.get()
})
