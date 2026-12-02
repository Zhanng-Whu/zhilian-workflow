const test = require('node:test'), assert = require('node:assert/strict')
const { todoEntry } = require('../.test-build/features/spaces/workspaceEntry.js')
test('personal todo navigation opens the relevant node panel without inventing a target', () => {
  assert.deepEqual(todoEntry({kind:'MESSAGE_APPROVAL',nodeId:'human'}), {nodeId:'human',panel:'approvals'})
  assert.deepEqual(todoEntry({kind:'HUMAN_REQUEST',nodeId:'human'}), {nodeId:'human',panel:'requests'})
  assert.deepEqual(todoEntry({kind:'PUBLICATION_REVIEW',nodeId:'xhs'}), {nodeId:'xhs',panel:'overview'})
  assert.equal(todoEntry({kind:'MESSAGE_APPROVAL',nodeId:''}), undefined)
})
