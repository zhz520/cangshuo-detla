import assert from 'node:assert/strict'
import {readFileSync,readdirSync} from 'node:fs'
import {test} from 'node:test'
import {categoryTree} from '../src/views/product/categoryTree.js'

test('admin reread retains sizes, sort order and disabled children',()=>{
  const rows=[{id:4,parentId:'2',status:0,iconSize:24},{id:2,parentId:0,iconSize:37},
    {id:1,parentId:null,iconSize:80},{id:3,parentId:2,status:1,iconSize:56}]
  const tree=categoryTree(rows)
  assert.deepEqual(tree.map(row=>row.iconSize),[37,80])
  assert.deepEqual(tree[0].children.map(row=>[row.status,row.iconSize]),[[0,24],[1,56]])
  assert.ok(!('children' in rows[1]))
})

test('both static frontends ship the same category icon URLs',()=>{
  const admin=new URL('../public/static/category-icons/',import.meta.url)
  const h5=new URL('../../delta-h5/public/static/category-icons/',import.meta.url)
  const files=readdirSync(admin).sort()
  assert.ok(files.includes('headset.svg'))
  assert.deepEqual(readdirSync(h5).sort(),files)
  for(const name of files) {
    const svg=dir=>readFileSync(new URL(name,dir),'utf8').replaceAll('\r\n','\n')
    assert.equal(svg(h5),svg(admin),name)
  }
})
