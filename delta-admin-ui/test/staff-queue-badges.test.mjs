import assert from 'node:assert/strict'
import test from 'node:test'
import { workbenchBadges } from '../src/utils/workbench-links.js'
import { changesStaffBadges } from '../src/utils/staff-badge-events.js'

test('nine staff menu counts: receipts do not complete reviews; fulfillment merges, chat counts conversations', () => {
  const kinds = ['REFUND', 'IDENTITY', 'COMPLAINT', 'ENROLLMENT', 'WITHDRAW', 'DEPOSIT_REFUND', 'RELAY', 'REPLACE', 'GRAB_RISK', 'CHAT']
  const summary = { categories: kinds.map(kind => ({ kind, pending: 2, unread: 0 })), chatUnread: 7, chatUnreadSessions: 3 }
  assert.deepEqual(workbenchBadges(summary), { top: 18, menu: {
    '/refund': 2, '/user/identity-review': 2, '/complaint': 2, '/player': 2, '/withdraw': 2,
    '/deposit-refunds': 2, '/fulfillment-review': 4, '/grab-risk': 2, '/chat/service': 3
  } })
  assert.deepEqual(workbenchBadges(summary, path => path === '/deposit-refunds'), { top: 2, menu: { '/deposit-refunds': 2 } })
  assert.deepEqual(workbenchBadges(null), { top: 0, menu: {} })
})

test('only relevant completed mutations are candidates for badge refresh', () => {
  for (const [method, url] of [['put','/admin/identity/applications/7'], ['post','/cs/refunds/7/approve'],
    ['put','/cs/complaint/7/resolve'], ['post','/admin/player/batch/reject'], ['put','/cs/player/7/audit'],
    ['put','/admin/withdraw/7/process'], ['put','/cs/deposit-refunds/7/review'], ['post','/cs/relay/7/approve'],
    ['put','/cs/replace/7/reject'], ['post','/admin/grab-risk/events/7/review'], ['post','/common/chat/message/read'],
    ['post','/common/chat/session/7/transfer'], ['post','/message/read-all']]) {
    assert.ok(changesStaffBadges({ method, url }), url)
    assert.equal(changesStaffBadges({ method: 'get', url }), false)
  }
  assert.equal(changesStaffBadges({ method: 'post', url: '/admin/grab-risk/whitelist' }), false)
})
