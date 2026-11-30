import { readFileSync,existsSync } from 'node:fs'
import { strict as assert } from 'node:assert'

const paths = new URL('../../contracts/',import.meta.url)
const load=(name)=>JSON.parse(readFileSync(new URL(name,paths),'utf8'))
const inventory=load('h5-route-migration.json')
const spec=load('h5-ui-parity.json')
assert.match(spec.baseline.commit,/^[a-f0-9]{40}$/)
const states=new Set(['local-tested','review-pending','real-pending','gap','verified'])
assert(new Set(spec.groups.map(g=>g.id)).size===spec.groups.length,'Duplicate parity group')
const covered=new Set()
for(const group of spec.groups){
  assert(group.role&&states.has(group.level)&&group.routes.length&&group.acceptance.length&&group.test.length,group.id)
  for(const name of group.test){
    assert(/^[a-z-]+\.pw\.ts$/.test(name)&&existsSync(new URL('../e2e/'+name,import.meta.url)),group.id+': '+name)
  }
  for(const route of group.routes){
    assert(!covered.has(route),'Duplicate parity route: '+route);covered.add(route)
  }
  assert.equal(group.open.length===0,group.level==='verified','Unverified groups need an explicit remaining item: '+group.id)
  if(group.level==='verified') assert(group.evidence?.trim(),'Signed-off evidence reference required: '+group.id)
}
assert.deepEqual([...covered].sort(),inventory.map(row=>row.legacy).sort(),'Every old route must be in the journey audit')
const blockers=spec.groups.filter(g=>g.level!=='verified')
console.log(`UI/feature parity: ${covered.size} legacy routes in ${spec.groups.length} groups; ${blockers.length} groups not signed off`)
for(const group of blockers)console.log(`[${group.level}] ${group.id}: ${group.open.join(' ')}`)
if(process.argv.includes('--release')&&blockers.length)process.exitCode=1
