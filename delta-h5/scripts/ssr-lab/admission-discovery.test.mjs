import{test}from'node:test'
import assert from'node:assert/strict'
import{prioritizeAdmission as arrange}from'./admission-discovery.mjs'
const a='<link rel="stylesheet" crossorigin href="/assets/base-1.css">',b='<link rel="stylesheet" href="/assets/home-2.css" crossorigin>',early='<script type="module" src="/early.js"></script>'
const body='</head><body><template id="delta-home-markup">&lt;link&gt;</template><script src="/ssr-home-admit.js"></script></body></html>'
const doc='<html lang="zh-CN" data-home-ssr><head><meta charset="utf-8">'+early+a+b+body
test('moves known CSS ahead of app downloads in original cascade order without changing body or script execution',()=>{
 const c=arrange(doc);assert.ok(c!==doc&&c.endsWith(body));assert.equal(c.match(/<script[^>]*>/g).join(),doc.match(/<script[^>]*>/g).join())
 assert.ok(c.indexOf('as="script"')<c.indexOf(a)&&c.indexOf(a)<c.indexOf(b)&&c.indexOf(b)<c.indexOf(early))
 assert.equal(c.match(/rel="stylesheet"/g).length,2);assert.equal(arrange(c),c)
})
test('plain, changed, non-SSR and missing-guard documents remain byte-identical',()=>{
 for(const c of [doc.replace(' data-home-ssr',''),doc.replace('/ssr-home-admit.js','/unrelated.js'),doc.replace(a,'<link rel="stylesheet" media="print" href="other.css">'),'<html></html>'])assert.equal(arrange(c),c)
})

test('a font-selected SSR response preserves the selected preload and the existing admission priority',()=>{
 const font='<link rel="preload" as="font" type="font/woff2" crossorigin href="/static/site-fonts/DeltaScript-core.woff2">'
 const selected=doc.replace('data-home-ssr>', 'data-home-ssr data-site-font="lxgw-wenkai">').replace('</head>',font+'</head>')
 const result=arrange(selected)
 assert.ok(result.includes(font))
 assert.ok(result.includes('as="script"'))
 assert.equal(arrange(result),result)
})
