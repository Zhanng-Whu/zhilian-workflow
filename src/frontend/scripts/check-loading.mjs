import { readFileSync, statSync } from 'node:fs'
import { resolve } from 'node:path'
import { gzipSync } from 'node:zlib'
import assert from 'node:assert/strict'

const root = resolve(import.meta.dirname, '../dist')
const manifest = JSON.parse(readFileSync(resolve(root, '.vite/manifest.json'), 'utf8'))
function eager(key, seen = new Set()) {
  if (seen.has(key)) return seen
  assert(manifest[key], `Missing manifest entry: ${key}`)
  seen.add(key)
  for (const dependency of manifest[key].imports || []) eager(dependency, seen)
  return seen
}
const initial = eager('index.html')
const entryFor = suffix => Object.keys(manifest).find(key => key.endsWith(suffix) || manifest[key].name === suffix.replace(/\.tsx$/, ''))
for (const suffix of ['BusinessWorkspace.tsx', 'Canvas.tsx', 'XiaohongshuNodePanel.tsx', 'HighlightedCode.tsx', 'PersonalHome.tsx']) {
  const key = entryFor(suffix)
  assert(key && !initial.has(key), `${suffix} must remain deferred from the login page`)
}
const highlighter = entryFor('HighlightedCode.tsx')
for (const suffix of ['Canvas.tsx', 'XiaohongshuNodePanel.tsx', 'ConversationHistory.tsx']) {
  const key = entryFor(suffix)
  assert(key && !eager(key).has(highlighter), `Opening ${suffix} must not load syntax grammars without code`)
}
const assets = [...initial].filter(key => manifest[key].file.endsWith('.js')).map(key => {
  const file = manifest[key].file, path = resolve(root, file)
  return { file, bytes: statSync(path).size, gzipBytes: gzipSync(readFileSync(path)).length }
})
const initialGzipBytes = assets.reduce((total, asset) => total + asset.gzipBytes, 0)
assert(initialGzipBytes < 100_000, `Initial JavaScript exceeds 100 KB gzip: ${initialGzipBytes}`)
assert(!/https:\/\/fonts\.(googleapis|gstatic)\.com/.test(readFileSync(resolve(root, 'index.html'), 'utf8')), 'Landing page must not block on Google Fonts')
console.log(JSON.stringify({ passed: true, initialGzipBytes, assets, limits: 'Build dependency/size guard; not a network latency or paint benchmark.' }, null, 2))
