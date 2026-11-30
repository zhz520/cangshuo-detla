import assert from 'node:assert/strict'
import test from 'node:test'
import {detailDocument,isPlainDetailDocument} from './detail-document.mjs'
const view='src/features/catalog/ProductView.vue'
const template='<html><head><link rel="stylesheet" href="/assets/shared.css"><script type="module" src="/assets/main.js"></script></head><body><div id="app"></div></body></html>'
const manifest={ [view]:{src:view,file:'assets/product.js',isDynamicEntry:true,css:['assets/detail.css'],imports:['common'],dynamicImports:['chat']},
  common:{file:'assets/main.js',imports:['leaf'],css:['assets/shared.css']},leaf:{file:'assets/text.js',imports:['common']},chat:{file:'assets/chat.js'}}
test('links exactly the missing static closure, leaves body untouched and CSS inert',()=>{
 const r=detailDocument(template,manifest)
 assert.deepEqual(r.files,['assets/product.js','assets/detail.css','assets/text.js'])
 assert.equal(r.html.split('<body>')[1],template.split('<body>')[1]);assert.ok(r.html.includes('rel="preload" as="style"'))
 assert.ok(!r.html.includes('assets/chat.js'))
})
test('rejects missing chunks, non-built/public data paths and repeat processing',()=>{
 assert.throws(()=>detailDocument(template,{...manifest,common:undefined}))
 for(const file of ['/api/product/7','https://example.invalid/a.js','assets/a/b.js','assets/x.js?token=q'])assert.throws(()=>detailDocument(template,{...manifest,leaf:{file}}))
 assert.throws(()=>detailDocument(detailDocument(template,manifest).html,manifest))
})
test('serves the special shell only for positive canonical ID plain browser documents',()=>{
 assert.ok(isPlainDetailDocument('GET','/products/73','document'))
 for(const path of ['/','/products/0','/products/01','/products/1?player=2','/products/19/a','/products/12345678901234567890','/api/app/product/1','/messages/1','/login'])assert.ok(!isPlainDetailDocument('GET',path,'document'))
 for(const [m,d] of [['HEAD','document'],['POST','document'],['GET','empty'],['GET',undefined]])assert.ok(!isPlainDetailDocument(m,'/products/73',d))
})
