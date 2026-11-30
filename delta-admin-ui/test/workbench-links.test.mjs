import test from 'node:test'
import assert from 'node:assert/strict'
import {taskLocation, taskPaths, workbenchBadges} from '../src/utils/workbench-links.js'

test('fulfillment tasks keep their type and task id in the route query', () => {
  assert.equal(taskPaths.RELAY, '/fulfillment-review')
  assert.equal(taskPaths.REPLACE, '/fulfillment-review')
  assert.deepEqual(taskLocation({kind: 'RELAY', id: 'r-1'}), {
    path: '/fulfillment-review', query: {type: 'relay', taskId: 'r-1'}
  })
  assert.deepEqual(taskLocation({kind: 'REPLACE', id: 'p-2'}), {
    path: '/fulfillment-review', query: {type: 'replace', taskId: 'p-2'}
  })
})

test('identity deep link keeps the application id; reading does not clear pending review badges', () => {
  const path = '/user/identity-review'
  assert.deepEqual(taskLocation({ kind: 'IDENTITY', id: '7' }), { path, query: { taskId: '7' } })
  function summary(pending, unread) {
    return { unread: unread + 2, pendingIdentityReviewCount: pending, categories: [
      { kind: 'ASSIGN', unread: 2 }, { kind: 'IDENTITY', unread, pending }
    ] }
  }
  const three = { top: 3, menu: { '/order/list': 2, [path]: 1 } }
  assert.deepEqual(workbenchBadges(summary(1, 1)), three)
  assert.deepEqual(workbenchBadges(summary(1, 0)), three)
  assert.deepEqual(workbenchBadges(summary(0, 0)), { top: 2, menu: { '/order/list': 2 } })
  assert.deepEqual(workbenchBadges({ unread: 0, pendingIdentityReviewCount: 0, categories: [] }), { top: 0, menu: {} })
})
