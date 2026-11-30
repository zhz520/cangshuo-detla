// Offline acceptance of the two opposite-order cold-start runs. No browser or API access.
import assert from 'node:assert/strict'
import {createHash} from 'node:crypto'
import {lstat, readFile, readdir} from 'node:fs/promises'
import {join, resolve} from 'node:path'
import {pathToFileURL} from 'node:url'

export async function artifactDigest(dir) {
  assert((await lstat(dir)).isDirectory(), 'expected an actual dist directory')
  const tree=createHash('sha256')
  let files=0, indexSha256
  async function visit(prefix) {
    const entries=await readdir(join(dir,prefix),{withFileTypes:true})
    entries.sort((a,b)=>a.name < b.name ? -1 : a.name > b.name ? 1 : 0)
    for(const entry of entries) {
      const relative=prefix+entry.name
      if(entry.isDirectory()) { await visit(relative+'/'); continue }
      assert(entry.isFile(), 'dist must contain only regular files and directories')
      const digest=createHash('sha256').update(await readFile(join(dir,relative))).digest('hex')
      tree.update(relative+'\0'+digest+'\0');files++
      if(relative==='index.html') indexSha256=digest
    }
  }
  await visit('')
  assert(indexSha256,'missing index.html')
  return {artifactSha256:tree.digest('hex'),indexSha256,files}
}

const median=a=>{const s=a.toSorted((x,y)=>x-y),i=Math.floor(s.length/2);return s.length%2?s[i]:(s[i-1]+s[i])/2}
export function evaluate(forward,reverse,base,candidate) {
  assert.notEqual(base.artifactSha256,candidate.artifactSha256,'baseline and candidate must be different artifacts')
  assert(forward.browser && forward.browser===reverse.browser,'browser changed between orders')
  const rows=[[],[]]
  for(const [pass,r] of [forward,reverse].entries()) {
    assert.equal(r.profile,'CDP 50ms, 200kB/s down, 3x CPU')
    assert.equal(r.width,390);assert.equal(r.height,844);assert.equal(r.banner,'empty')
    assert.equal(r.trials,9);assert.equal(r.bundles.length,2)
    for(const [slot,bundle] of r.bundles.entries()) {
      const arm=pass===0?slot:1-slot,expected=[base,candidate][arm]
      for(const key of ['artifactSha256','indexSha256','files']) assert.equal(bundle[key],expected[key],'artifact mismatch: '+key)
      assert.equal(bundle.samples.length,9,'missing samples')
      for(const x of bundle.samples) {
        assert([x.contentMs,x.hitMs,x.agePolicyEnd,x.productResponseEnd,x.jsDecodedBytes].every(n=>Number.isFinite(n)&&n>0),'invalid timing sample')
        assert(x.hitMs>=x.contentMs,'hit recorded before product existed')
        rows[arm].push(x)
      }
    }
  }
  const measures=rows.map(r=>({visibleMs:median(r.map(x=>x.contentMs)),hitMs:median(r.map(x=>x.hitMs))}))
  const [old,next]=measures
  return {pairs:rows[0].length,baseline:old,candidate:next,
    fasterPairs:rows[1].filter((x,i)=>x.contentMs<rows[0][i].contentMs).length,
    under800:rows[1].filter(x=>x.contentMs<800).length,
    visibleAndHitUnder800:rows[1].filter(x=>x.contentMs<800 && x.hitMs<800).length,
    passed:next.visibleMs<800 && next.hitMs<800 && next.visibleMs<=old.visibleMs && next.hitMs<=old.hitMs}
}

if(process.argv[1] && pathToFileURL(resolve(process.argv[1])).href===import.meta.url) {
  const args=process.argv.slice(2)
  assert.equal(args.length,4,'node scripts/check-entry-budget.mjs BASE_DIST CANDIDATE_DIST FORWARD.json REVERSE.json')
  const [base,candidate,fwd,rev]=await Promise.all([
    artifactDigest(args[0]),artifactDigest(args[1]),...args.slice(2).map(async path=>JSON.parse((await readFile(path,'utf8')).replace(/^\uFEFF/,'')))
  ])
  const result=evaluate(fwd,rev,base,candidate)
  console.log(JSON.stringify(result,null,2))
  if(!result.passed) process.exitCode=1
}
