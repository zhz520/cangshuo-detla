import test from 'node:test'
import assert from 'node:assert/strict'
import { register } from 'node:module'

const moduleURL = code => 'data:text/javascript,' + encodeURIComponent(code)
const transport = moduleURL('export default config => config')
register(moduleURL('export function resolve(s,c,n){return n(s==="@/utils/request"?' + JSON.stringify(transport) + ':s,c)}'), import.meta.url)
const { adminUserMembershipLevels, adminUserSetMembershipLevel } = await import('../src/api/users.js')

test('assignment reads the user-management catalog, not the system configuration editor', () => {
  assert.deepEqual(adminUserMembershipLevels(), { url: '/admin/user/membership-levels', method: 'get', loading: false, silent: true })
})

test('manual membership sends only the persisted level ID or an explicit null to clear it', () => {
  for (const manualLevelId of [7631, null]) {
    assert.deepEqual(adminUserSetMembershipLevel(217, manualLevelId), {
      url: '/admin/user/217/membership-level', method: 'put', data: { manualLevelId }, silent: true
    })
  }
})
test('reject ambiguous IDs instead of inadvertently clearing a stored override', () => {
  for (const id of [undefined, 0, -1, 1.5, '', '1', {}, NaN, 2**53]) {
    assert.throws(() => adminUserSetMembershipLevel(217, id), TypeError)
    assert.throws(() => adminUserSetMembershipLevel(id, null), TypeError)
  }
})
