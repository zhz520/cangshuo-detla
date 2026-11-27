let pending = null

export function rememberTabMotion(from, destination) {
  if (!Number.isInteger(from) || from < 0) return
  pending = { from, destination, at: Date.now() }
}

export function takeTabMotion(destination) {
  if (pending && Date.now() - pending.at > 3000) pending = null
  if (!pending || pending.destination !== destination) return null
  const value = pending
  pending = null
  return value
}

