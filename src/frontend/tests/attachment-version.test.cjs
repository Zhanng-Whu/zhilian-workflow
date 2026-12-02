const test = require('node:test')
const assert = require('node:assert/strict')
const { receiptForAttachment, findArtifactForAttachment } = require('../.test-build/features/nodes/components/attachmentUtils.js')
test('same basename never substitutes another task file', () => {
  const files=[{id:'other',fileName:'tasks/other/r1/report.md'}]
  assert.equal(findArtifactForAttachment(files,'tasks/current/r1/report.md'),undefined)
})
test('managed message pins destination artifact and version instead of latest name', () => {
  const receipt={nodeId:'human',artifactId:'file',fileName:'tasks/task/r1/report.md',version:1,sha256:'abc'}
  const message={toNodeId:'human',instructionRevision:1,artifactManifestJson:JSON.stringify([receipt])}
  assert.deepEqual(receiptForAttachment(message,receipt.fileName),receipt)
  assert.throws(()=>receiptForAttachment(message,'report.md'))
  assert.throws(()=>receiptForAttachment({...message,artifactManifestJson:undefined},receipt.fileName))
  assert.throws(()=>receiptForAttachment({...message,toNodeId:'other'},receipt.fileName))
})
