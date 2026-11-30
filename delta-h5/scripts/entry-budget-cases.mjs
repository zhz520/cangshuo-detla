import assert from 'node:assert/strict'
import {join} from 'node:path'
import {tmpdir} from 'node:os'
import {mkdir,mkdtemp,rm,writeFile} from 'node:fs/promises'
import {artifactDigest,evaluate} from './check-entry-budget.mjs'

// Synthetic report inputs test the gate, not the app's measured performance.
const base={artifactSha256:'a'.repeat(64),indexSha256:'1'.repeat(64),files:2}
const next={...base,artifactSha256:'b'.repeat(64)}
const arm=(id,ms)=>({...id,samples:Array.from({length:9},()=>({
  contentMs:ms,hitMs:ms+1,agePolicyEnd:10,productResponseEnd:20,jsDecodedBytes:64000
}))})
const report=(...bundles)=>({profile:'CDP 50ms, 200kB/s down, 3x CPU',width:390,height:844,
  browser:'local-test',banner:'empty',trials:9,bundles})
function reports(old=1000,ms=750) {
  return [report(arm(base,old),arm(next,ms)),report(arm(next,ms),arm(base,old))]
}
export function registerBudgetCases(test) {
  test('evaluates raw pairs, never a supplied summary',()=>{
    const [f,r]=reports();f.bundles[1].median={contentMs:10000}
    const result=evaluate(f,r,base,next)
    assert.deepEqual([result.pairs,result.fasterPairs,result.under800,result.passed],[18,18,18,true])
  })
  test('800ms is exclusive and a slower interactive result cannot pass',()=>{
    for(const [old,ms] of [[1000,800],[700,750]]) assert.equal(evaluate(...reports(old,ms),base,next).passed,false)
    const [f,r]=reports()
    for(const s of [...f.bundles[1].samples,...r.bundles[0].samples]) s.hitMs=1100
    assert.equal(evaluate(f,r,base,next).passed,false)
  })
  test('a visible card with a late hit fails even when both times beat the baseline',()=>{
    for(const [hit,passed] of [[799.9,true],[800,false],[801,false]]) {
      const [f,r]=reports(1000,750)
      for(const s of [...f.bundles[1].samples,...r.bundles[0].samples]) s.hitMs=hit
      const result=evaluate(f,r,base,next)
      assert.equal(result.passed,passed)
      assert.equal(result.under800,18) // historical visibility-only count
      assert.equal(result.visibleAndHitUnder800,passed ? 18 : 0)
    }
  })
  test('rejects repeated order, wrong build, bad profile, incomplete or invalid samples',()=>{
    const [f]=reports();assert.throws(()=>evaluate(f,f,base,next))
    for(const change of [r=>{r.width=440},r=>{r.height=640},r=>{r.browser='other'},
      r=>{r.profile='loopback'},r=>{r.banner='tenant'},r=>{r.bundles[0].artifactSha256=base.artifactSha256},
      r=>{r.bundles[0].samples.pop()},r=>{r.bundles[0].samples[0].agePolicyEnd=null},
      r=>{r.bundles[1].samples[0].hitMs=5}]) {
      const [a,b]=reports();change(b);assert.throws(()=>evaluate(a,b,base,next))
    }
  })
  test('binds every shipped asset, not just the HTML index',async()=>{
    const dir=await mkdtemp(join(tmpdir(),'delta-entry-budget-'))
    try {
      await mkdir(join(dir,'assets'));await writeFile(join(dir,'index.html'),'same index')
      const js=join(dir,'assets','runtime.js');await writeFile(js,'version one')
      const first=await artifactDigest(dir);await writeFile(js,'version two')
      const second=await artifactDigest(dir)
      assert.equal(first.files,2);assert.equal(first.indexSha256,second.indexSha256)
      assert.notEqual(first.artifactSha256,second.artifactSha256)
    } finally {await rm(dir,{recursive:true,force:true})}
  })
}
