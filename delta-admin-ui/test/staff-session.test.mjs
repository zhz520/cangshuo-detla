import test from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { createStaffRenewal, sameStaffSession, foregroundActivity, confirmStaffLogout } from '../src/utils/staff-session.js'

// Unsigned UI scheduling hints, never presented to a server.
function tab() {
  const family = randomBytes(16).toString('hex')
  const make = (n, renewAt) => '.' + Buffer.from(JSON.stringify({ uuid: family + '.' + n, renewAt })).toString('base64url') + '.'
  return { old: make(1, 1), next: make(2, 5000) }
}
test('parallel requests wait for one rotation, then each dispatches only once', async () => {
  const s = tab()
  let value = s.old, renewals = 0, sent = 0
  const ready = createStaffRenewal({ read: () => value, write: v => value = v, now: () => 2000,
    active: () => true, renew: async () => { renewals++; return { data: { token: s.next } } } })
  await Promise.all(Array.from({ length: 20 }, async () => { assert.ok(await ready(value) === s.next); sent++ }))
  assert.ok(await ready(value) === s.next)
  assert.equal(renewals, 1)
  assert.equal(sent, 20)
})
test('delayed renewal cannot resurrect a logged-out session or switch a queued write to another account', async () => {
  for (const replacement of [null, tab().old]) {
    const s = tab()
    let value = s.old, complete, entered
    const started = new Promise(resolve => entered = resolve)
    const ready = createStaffRenewal({ read: () => value, write: v => value = v, now: () => 2,
      active: () => true, renew: () => { entered(); return new Promise(resolve => complete = resolve) } })
    const pending = ready(value)
    await started; value = replacement; complete({ data: { token: s.next } })
    await assert.rejects(pending, /身份已变更/)
    assert.ok(value === replacement)
  }
})
test('background polling and legacy/non-staff credentials do not extend the lease', async () => {
  const s = tab()
  const ready = createStaffRenewal({ read: () => s.old, write: assert.fail, renew: assert.fail, active: () => false })
  assert.ok(await ready(s.old) === s.old)
  assert.ok(await ready(null) === null)
  const listeners = {}
  const doc = { visibilityState: 'hidden', addEventListener: (key, fn) => listeners[key] = fn }
  const active = foregroundActivity(doc)
  assert.equal(active(), false)
  doc.visibilityState = 'visible'; listeners.keydown({ isTrusted: false }); assert.equal(active(), false)
  listeners.keydown({ isTrusted: true }); assert.equal(active(), true)
  assert.equal(sameStaffSession(s.old, tab().old), false)
})
test('temporary refresh error blocks the business write without clearing login and a later request may renew', async () => {
  const s = tab()
  let value = s.old, calls = 0
  const ready = createStaffRenewal({ read: () => value, write: v => value = v, active: () => true,
    renew: async () => { if (++calls === 1) throw Error('offline'); return { data: { token: s.next } } } })
  await assert.rejects(ready(value), /offline/)
  assert.ok(value === s.old)
  assert.ok(await ready(value) === s.next)
})

test('logout targets the original family and retries only an idempotent same-family rotation', async () => {
  const s = tab()
  let value = s.old, calls = 0
  await confirmStaffLogout(value, () => value, async expected => {
    calls++
    if (calls === 1) { assert.ok(expected === s.old); value = s.next; throw { code: 401 } }
    assert.ok(expected === s.next)
  })
  assert.equal(calls, 2)
  calls = 0
  await confirmStaffLogout(value, () => tab().old, async () => { calls++; throw { code: 401 } })
  assert.equal(calls, 1)
  await assert.rejects(confirmStaffLogout(value, () => value, async () => { throw Error('offline') }), /offline/)
})
