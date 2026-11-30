import { readFileSync } from 'node:fs'
import { strict as assert } from 'node:assert'
import { legacyDestination } from '../src/app/legacy.ts'
import { legacyExample } from './legacy-link-fixture.ts'

const output = new URL('../../contracts/h5-route-migration.json', import.meta.url)
const inventory = JSON.parse(readFileSync(output, 'utf8'))
const paths = inventory.map(({ legacy, title, group }) => ({ legacy, title, group }))
assert.equal(new Set(paths.map(row => row.legacy)).size, paths.length, 'duplicate legacy route')
assert(inventory.every(row => {
  if (row.status === 'pending') return row.target === null
  if (typeof row.target !== 'string' || !row.target.startsWith('/')) return false
  if (row.status === 'partial') return Array.isArray(row.remaining) && row.remaining.length > 0
  return row.status === 'local'
}))
const records = readFileSync(new URL('../src/app/routes.ts', import.meta.url), 'utf8')
const newPaths = new Set([...records.matchAll(/\{ path: '([^']+)'/g)].map(([, path]) => path.replace(/:\w+\(\\\\d\+\)/g, ':id')))
for (const row of inventory.filter(row => row.target)) {
  assert(newPaths.has(row.target), `Vue route not registered: ${row.target}`)
  const actual = legacyDestination('/', '', '#' + legacyExample(row.legacy,row.target,'314'))?.split('?')[0]
  assert.equal(actual, row.target.replace(':id', '314'), `Legacy link not routed: ${row.legacy}`)
}
const count = status => inventory.filter(row => row.status === status).length
console.log(`Legacy inventory: ${paths.length} entries; ${count('local')} local, ${count('partial')} partial, ${count('pending')} pending`)
if (process.argv.includes('--cutover')) {
  assert.equal(count('partial') + count('pending'), 0, '520 切换前必须完成剩余旧路由；本检查通过也不替代真实公众号与资金验收')
}
