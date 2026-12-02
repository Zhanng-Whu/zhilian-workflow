const test = require('node:test')
const assert = require('node:assert/strict')
const stored = new Map()
global.localStorage = { getItem: key => stored.get(key) ?? null, setItem: (key, value) => stored.set(key, value), removeItem: key => stored.delete(key) }
global.window = new EventTarget()
const { getRequestScope, setRequestScope, scopedStorageKey } = require('../.test-build/shared/api/scope.js')
const { api, authApi, nodeApi, artifactApi, accountApi, setAuthToken, getAuthToken } = require('../.test-build/shared/api/client.js')
const { readXhsCache, writeXhsCache, xhsNodeCacheKey } = require('../.test-build/features/nodes/xiaohongshuCache.js')
const { loadJson, GROUPS_KEY } = require('../.test-build/features/canvas/storage.js')
const response = (config, data) => ({ config, data, status: 200, statusText: 'OK', headers: {} })

test('workspace storage does not import unattributed legacy canvas groups', () => {
  localStorage.setItem(GROUPS_KEY, JSON.stringify([{ name: 'legacy private group' }]))
  setRequestScope('account-A', 'workspace-A')
  const a = scopedStorageKey(GROUPS_KEY)
  assert.deepEqual(loadJson(a, []), [])
  localStorage.setItem(a, JSON.stringify([{ name: 'A group' }]))
  setRequestScope('account-A', 'workspace-B')
  assert.notEqual(scopedStorageKey(GROUPS_KEY), a)
  assert.deepEqual(loadJson(scopedStorageKey(GROUPS_KEY), []), [])
  setRequestScope('account-B', 'workspace-A')
  assert.notEqual(scopedStorageKey(GROUPS_KEY), a)
})

test('HTTP scope is captured before dispatch and old replies are cancelled after switching', async () => {
  setAuthToken('test-session')
  setRequestScope('account-A', 'workspace-A')
  let finish; let captured
  api.defaults.adapter = config => { captured = config; return new Promise(resolve => { finish = () => resolve(response(config, [{ id: 'private-A' }])) }) }
  const pending = nodeApi.getAll()
  assert.equal(captured.headers['X-Workspace-Id'], 'workspace-A')
  assert.equal(captured.headers.Authorization, 'Bearer test-session')
  setRequestScope('account-A', 'workspace-B')
  assert.equal(captured.signal.aborted, true)
  finish()
  await assert.rejects(pending, error => error.code === 'ERR_CANCELED')
  api.defaults.adapter = config => { assert.equal(config.headers['X-Workspace-Id'], 'workspace-B'); return Promise.resolve(response(config, [])) }
  assert.deepEqual(await nodeApi.getAll(), [])
})

test('late failures from a previous workspace cannot revoke the current login', async () => {
  setRequestScope('account-A', 'workspace-A')
  setAuthToken('still-current')
  let fail
  api.defaults.adapter = config => new Promise((_, reject) => { fail = () => reject({ config, response: { status: 401 } }) })
  const pending = nodeApi.getAll()
  setRequestScope('account-A', 'workspace-B')
  fail()
  await assert.rejects(pending)
  assert.equal(getAuthToken(), 'still-current')
})

test('an authentication response from a replaced session cannot restore the old account', async () => {
  setAuthToken('old-session')
  let finish
  api.defaults.adapter = config => new Promise(resolve => { finish = () => resolve(response(config, { account: { id: 'old-account' } })) })
  const pending = authApi.me()
  setAuthToken('new-session')
  finish()
  await assert.rejects(pending, error => error.code === 'ERR_CANCELED')
  assert.equal(getAuthToken(), 'new-session')
})

test('node responsibility reads the member list of the selected workspace', async () => {
  setRequestScope('account-A', 'workspace-B')
  api.defaults.adapter = config => {
    assert.equal(config.url, '/workspaces/workspace-B/members')
    return Promise.resolve(response(config, [{ accountId: 'member-B', name: 'B member', username: 'b', role: 'MEMBER' }]))
  }
  assert.deepEqual((await accountApi.getAll()).map(account => account.id), ['member-B'])
})

test('XHS panel cache persists while reopening but clears on workspace or account switch', () => {
  setRequestScope('account-A', 'workspace-A')
  const key = `${xhsNodeCacheKey('node') }connection:revision:query`
  writeXhsCache(key, { items: [{ title: 'private A' }] })
  assert.equal(readXhsCache(key).items[0].title, 'private A')
  setRequestScope('account-A', 'workspace-B')
  assert.equal(readXhsCache(key), null)
  assert.notEqual(xhsNodeCacheKey('node'), 'account-A:workspace-A:node:')
})

test('binary previews carry scope and cannot attach credentials to an external URL', async () => {
  let calls = 0
  api.defaults.adapter = config => { calls++; assert.equal(config.responseType, 'blob'); assert.equal(config.headers['X-Workspace-Id'], 'workspace-B'); return Promise.resolve(response(config, new Blob(['png'], { type: 'image/png' }))) }
  await artifactApi.downloadPreview('/api/integrations/xiaohongshu/drafts/a-b/assets/c-d')
  await assert.rejects(artifactApi.downloadPreview('https://example.com/asset'))
  assert.equal(calls, 1)
})

test('logout aborts the active scope and prevents scoped local storage access', () => {
  const snapshot = getRequestScope()
  setAuthToken(null)
  assert.equal(snapshot.signal.aborted, true)
  assert.equal(getRequestScope().workspaceId, '')
  assert.throws(() => scopedStorageKey('groups'), /选择工作空间/)
})

test('per-query HTTP cancellation leaves the organization and another node running',async()=>{
 setAuthToken('cancel-test');setRequestScope('cancel-account','same-org')
 const caller=new AbortController(),other=new AbortController(),captured=[]
 api.defaults.adapter=config=>new Promise((resolve,reject)=>{captured.push({config,resolve:()=>resolve(response(config,{items:[]}))});config.signal.addEventListener('abort',()=>reject(Object.assign(Error('cancelled'),{code:'ERR_CANCELED',config})),{once:true})})
 const {xiaohongshuApi}=require('../.test-build/shared/api/client.js')
 const first=xiaohongshuApi.search('node-a','keyword',false,caller.signal),second=xiaohongshuApi.search('node-b','keyword',false,other.signal)
 const rejected=assert.rejects(first,{code:'ERR_CANCELED'});caller.abort();await rejected
 assert.equal(captured[0].config.signal.aborted,true);assert.equal(captured[1].config.signal.aborted,false);assert.equal(getRequestScope().signal.aborted,false)
 captured[1].resolve();await second;assert.equal(captured[1].config.timeout,15000)
})
test('organization switch cancels an HTTP read even when the caller supplied its own signal',async()=>{
 setRequestScope('cancel-account','org-before');const caller=new AbortController();let captured
 api.defaults.adapter=config=>new Promise((_,reject)=>{captured=config;config.signal.addEventListener('abort',()=>reject(Object.assign(Error('cancelled'),{code:'ERR_CANCELED',config})),{once:true})})
 const pending=api.get('/nodes',{signal:caller.signal});const rejected=assert.rejects(pending,{code:'ERR_CANCELED'})
 setRequestScope('cancel-account','org-after');await rejected;assert.equal(captured.signal.aborted,true);assert.equal(caller.signal.aborted,false)
})
