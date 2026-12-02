const test = require('node:test')
const assert = require('node:assert/strict')
const { optionsFromContract, parseContract, instructionError } = require('../.test-build/features/tasks/taskContract.js')

test('revision form preserves explicit prohibitions and exact pinned versions', () => {
  const options = optionsFromContract({ revision: 3, originalInstruction: 'private source', deliveryKind: 'FILE', format: 'MD', allowDelegation: false, allowFileWrites: true,
    exactItemCount: null, inputs: [{ artifactId: 'artifact-a', version: 7, fileName: 'source.txt', sha256: 'hash' }] })
  assert.equal(options.allowDelegation, false)
  assert.equal(options.format, 'MD')
  assert.deepEqual(options.inputs, [{ artifactId: 'artifact-a', version: 7 }])
  assert.equal(options.revision, undefined)
  assert.equal(options.originalInstruction, undefined)
  assert.equal(options.exactItemCount, undefined)
})
test('legacy and malformed contracts do not invent versioned authorizations', () => {
  assert.deepEqual(parseContract('invalid'), {})
  assert.equal(parseContract('{"objective":"legacy"}').schemaVersion, undefined)
})
test('conflict explains merge and preservation of unsaved instruction', () => {
  assert.match(instructionError({ response: { status: 409 } }), /合并/)
  assert.match(instructionError({ response: { status: 409 } }), /仍保留/)
  assert.equal(instructionError({ response: { status: 400, data: { error: '输入版本已变化' } } }), '输入版本已变化')
})
