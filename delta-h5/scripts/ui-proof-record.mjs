// Record only results from a full green run of the fingerprinted source. This is a
// local acceptance artifact, not an automatic claim of visual compliance.
import assert from 'node:assert/strict'
import {readFileSync,writeFileSync,existsSync,readdirSync} from 'node:fs'
import {execFileSync} from 'node:child_process'
import {resolve,relative,isAbsolute} from 'node:path'
import {fileURLToPath} from 'node:url'
import {fingerprint,H} from './ui-page-audit.mjs'
import {cases} from './ui-proof-cases.mjs'
const args=process.argv.slice(2),digest=fingerprint()
if(args[0]==='--fingerprint'){console.log(digest);process.exit(0)}
const root=fileURLToPath(new URL('../../',import.meta.url))
function discover(){
  const env={...process.env};for(const k of ['PLAYWRIGHT_JSON_OUTPUT_FILE','PLAYWRIGHT_JSON_OUTPUT_NAME','PLAYWRIGHT_JSON_OUTPUT_DIR'])delete env[k]
  return JSON.parse(execFileSync(process.execPath,['node_modules/@playwright/test/cli.js','test','--list','--reporter=json'],{cwd:resolve(root,'delta-h5'),env,encoding:'utf8',maxBuffer:16*1024*1024}))
}
function matchCases(specs){
  return cases.map(([kind,file,title],i)=>{assert(specs.some(s=>s.file===file+'.pw.ts'&&s.title.startsWith(title)),'Evidence case missing: '+file+' / '+title);return i})
}
if(args[0]==='--check-cases'){
  const specs=[]
  function visit(s){for(const x of s.specs||[])specs.push({file:x.file.replaceAll('\\','/').split('/').at(-1),title:x.title});for(const child of s.suites||[])visit(child)}
  visit(discover())
  console.log('Matched',matchCases(specs).length,'evidence cases in',specs.length,'discovered browser tests')
  process.exit(0)
}
const [reportPath,reviewPath,started,base]=args
assert(args.length===4&&digest===started&&/^[a-f0-9]{40}$/.test(base),'Pass report.json, manually reviewed screenshot index, pre-run fingerprint and full baseline SHA')
const json=p=>JSON.parse(readFileSync(p,'utf8').replace(/^\uFEFF/,''))
const report=json(reportPath),review=json(reviewPath),specs=[]
assert(!report.errors.length&&!report.stats.skipped&&!report.stats.unexpected&&!report.stats.flaky&&report.stats.expected>0,'Incomplete or non-green report')
assert(report.config.metadata.uiSource===digest && report.config.metadata.uiBundle===H(readFileSync(resolve(root,'delta-h5/dist/index.html'))),'Evidence must come from the named source and the locally built production bundle')
assert(review.fingerprint===digest,'Screenshots evaluated for a different source')
function collect(s){for(const x of s.specs||[]){assert(x.ok&&x.tests.every(t=>t.results.length===1&&t.results[0].status==='passed'));specs.push({id:x.id,file:x.file.replaceAll('\\','/').split('/').at(-1),title:x.title})}for(const c of s.suites||[])collect(c)}
for(const s of report.suites)collect(s)
const expectedFiles=readdirSync(resolve(root,'delta-h5/e2e')).filter(x=>x.endsWith('.pw.ts'))
assert(expectedFiles.every(f=>specs.some(s=>s.file===f)),'Report missed an entire suite')
// A filtered run can contain at least one test from each file. Compare the IDs
// of every collected test against an unfiltered Playwright discovery pass.
const expected=discover()
function ids(s){return [...(s.specs||[]).map(x=>x.id),...(s.suites||[]).flatMap(ids)]}
assert.deepEqual(specs.map(s=>s.id).sort(),ids(expected).sort(),'Full inventory of Playwright tests was not executed')
const matched=matchCases(specs)
const git=(...argv)=>execFileSync('git',argv,{cwd:root,encoding:'utf8'}).trim()
const files=[...git('diff','--name-only',base,'--','delta-h5/src').split('\n'),...git('ls-files','--others','--exclude-standard','--','delta-h5/src').split('\n')].filter(x=>x.endsWith('.vue')).sort()
const visual={},dir=resolve(reviewPath,'..')
for(const [key,v] of Object.entries(review.visual)){
  assert(v.label?.length>0&&Array.isArray(v.images)&&v.images.length>0)
  visual[key]={label:v.label,images:v.images.map(img=>{
    const f=resolve(dir,img.path),r=relative(dir,f);assert(!isAbsolute(r)&&!r.startsWith('..')&&f.endsWith('.png')&&existsSync(f))
    const sha256=H(readFileSync(f));assert(img.sha256===sha256,'A reviewed image changed: '+img.path)
    return {file:img.path,sha256}
  })}
}
const record={fingerprint:digest,bundleSha256:report.config.metadata.uiBundle,baseline:base,tests:report.stats.expected,cases:matched,changedViews:[...new Set(files)],visual}
writeFileSync(resolve(root,'docs/ui/page-proof.json'),JSON.stringify(record,null,2)+'\n');console.log('Recorded',record.tests,'browser cases and',Object.keys(visual).length,'reviewed route states')
