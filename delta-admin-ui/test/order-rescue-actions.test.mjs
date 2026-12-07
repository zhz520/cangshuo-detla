import assert from 'node:assert/strict'
import { test } from 'node:test'
import { orderRescueActions } from '../src/views/order/order-rescue-actions.js'

const staff = { admin: false, staffId: 81, manage: true, refund: true }
const admin = { ...staff, admin: true }
const row = (status, fields) => ({ status, staffActionBlocks: '', ...fields })

test('single designated rescue never opens a batch override or exposes a stale hold', () => {
  const designated = row('ASSIGNED', { playerId: 2, designatedPlayerId: 2 })
  assert.equal(orderRescueActions(designated, admin).assign, true)
  assert.equal(orderRescueActions(designated, admin).batchAssign, false)
  assert.equal(orderRescueActions(designated, staff).release, true)
  assert.equal(orderRescueActions({ ...designated, staffActionBlocks: 'CLAIM' }, staff).release, false)
  assert.deepEqual(orderRescueActions({ ...designated, csId: 82 }, staff), {})
  assert.deepEqual(orderRescueActions({ ...designated, staffActionBlocks: undefined }, staff), {})
  const legacyPremium = orderRescueActions({ ...designated, staffActionBlocks: 'LEVEL' }, staff)
  assert.equal(legacyPremium.assign, false)
  assert.equal(legacyPremium.release, false)
  assert.equal(legacyPremium.refund, true)
})

test('refund is distinct from operational permission and blocks failed, open or unfunded orders', () => {
  for (const s of ['PAID', 'ASSIGNED', 'ACCEPTED', 'WAITING_TEAMMATE', 'IN_PROGRESS',
    'COMPLETED', 'CONFIRMED', 'REVIEWED', 'DISPUTED', 'ARBITRATED']) {
    assert.equal(orderRescueActions(row(s), { ...staff, manage: false }).refund, true, s)
    assert.equal(orderRescueActions(row(s, { staffActionBlocks: 'CLAIM' }), staff).refund, false, s)
    assert.equal(orderRescueActions(row(s, { staffActionBlocks: 'REFUND_PAYMENT' }), staff).refund, false, s)
  }
  assert.equal(orderRescueActions(row('CANCELLED'), staff).refund, false)
  assert.equal(orderRescueActions(row('COMPLETED'), { ...staff, refund: false }).refund, false)
})

test('public-pool collaboration and refund coexist without enabling deletion of booked orders', () => {
  assert.equal(orderRescueActions(row('WAITING_TEAMMATE'), staff).team, true)
  assert.equal(orderRescueActions(row('WAITING_TEAMMATE', { staffActionBlocks: 'BOOKED' }), staff).team, false)
  assert.equal(orderRescueActions(row('COMPLETED', { playerId: 2 }), admin).confirm, true)
  assert.equal(orderRescueActions(row('COMPLETED'), admin).confirm, false)
  assert.equal(orderRescueActions(row('COMPLETED', { playerId: 2, staffActionBlocks: 'CLAIM' }), admin).confirm, false)
  assert.equal(orderRescueActions(row('CONFIRMED'), admin).remove, false)
  assert.equal(orderRescueActions(row('CANCELLED', { staffActionBlocks: 'UNPAID_WRITE' }), admin).remove, false)
  assert.equal(orderRescueActions(row('CANCELLED'), admin).remove, true)
})
