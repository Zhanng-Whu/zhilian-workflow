const test = require('node:test'), assert = require('node:assert/strict')
const { xhsGalleryImages } = require('../.test-build/features/nodes/xiaohongshuMedia.js')
test('detail image selection prefers preview and retains explicit high resolution', () => {
  assert.deepEqual(xhsGalleryImages([{urlPre:'http://cdn.example/a-small',urlDefault:'https://cdn.example/a-full'}]),
    [{preview:'https://cdn.example/a-small',full:'https://cdn.example/a-full'}])
})
test('malformed preferred URLs cannot conceal valid fallbacks or reach image elements', () => {
  assert.deepEqual(xhsGalleryImages([{urlPre:'javascript:alert(1)',urlDefault:'https://user:secret@cdn.example/private',url:'https://cdn.example/safe'}]),
    [{preview:'https://cdn.example/safe',full:'https://cdn.example/safe'}])
  assert.deepEqual(xhsGalleryImages([{urlPre:'data:image/png;base64,abc'},{urlDefault:'file:///tmp/private'},null,4]),[])
})
test('missing preview, missing full image and empty lists retain usable images in order', () => {
  const urls=['https://cdn.example/a','https://cdn.example/b','https://cdn.example/c']
  assert.deepEqual(xhsGalleryImages([{urlDefault:urls[0]},{urlPre:urls[1]},{url:urls[2]}]),urls.map(url=>({preview:url,full:url})))
  assert.deepEqual(xhsGalleryImages(null),[]);assert.deepEqual(xhsGalleryImages({}),[])
})
