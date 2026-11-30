// Untrusted scheduling hints only. All signatures, roles, deadlines and generations are checked by the server.
function hints(value) {
  try {
    const raw = value.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
    const { uuid, renewAt } = JSON.parse(atob(raw))
    if (!Number.isSafeInteger(renewAt) || typeof uuid !== 'string') return null
    const ref = /^([a-f0-9]{32})\.(\d+)$/.exec(uuid)
    return ref ? { family: ref[1], renewAt } : null
  } catch { return null }
}

export function sameStaffSession(a, b) {
  if (!a || !b) return false
  return a === b || Boolean(hints(a)?.family && hints(a).family === hints(b)?.family)
}

export function createStaffRenewal({ read, write, renew, active, now = Date.now }) {
  const pending = new Map()
  return async function ready(original) {
    const hint = hints(original)
    if (!hint || now() < hint.renewAt || !active()) return original
    if (!pending.has(original)) {
      const task = Promise.resolve().then(async () => {
        if (read() === original) {
          let next
          try { next = (await renew(original))?.data?.token }
          catch (error) {
            // Another tab may have completed the rotation while this response was in flight.
            const current = read()
            if (current !== original && sameStaffSession(original, current)) return current
            throw error
          }
          if (!sameStaffSession(next, original)) throw new Error('续期未完成，请重试')
          if (read() === original) write(next)
        }
        const current = read()
        if (!sameStaffSession(original, current)) throw new Error('登录身份已变更，请重试')
        return current
      }).finally(() => pending.delete(original))
      pending.set(original, task)
    }
    return pending.get(original)
  }
}

export function foregroundActivity(doc) {
  let last = doc.visibilityState === 'visible' ? Date.now() : 0
  const touch = e => { if (e.isTrusted && doc.visibilityState === 'visible') last = Date.now() }
  for (const event of ['pointerdown', 'keydown', 'scroll', 'visibilitychange']) {
    doc.addEventListener(event, touch, { passive: true, capture: true })
  }
  return () => doc.visibilityState === 'visible' && Date.now() - last < 300_000
}

export async function confirmStaffLogout(original, read, revoke) {
  let expected = original
  for (let attempt = 0; expected && attempt < 2; attempt++) {
    try { await revoke(expected); return }
    catch (error) {
      if ((error.response?.status ?? error.code) !== 401) throw error
      const current = read()
      if (current === expected || !sameStaffSession(expected, current)) return
      expected = current // A concurrent tab rotated the same family; logout is idempotent.
    }
  }
  if (expected) throw new Error('未能确认退出，请重试')
}
