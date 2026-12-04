const TOKEN_KEY = globalThis.__CANGSHUO_INSTANCE__?.adminTokenKey || 'delta_admin_token'
const USER_KEY = globalThis.__CANGSHUO_INSTANCE__?.adminUserKey || 'delta_admin_user'

export function getToken() {
  try { return localStorage.getItem(TOKEN_KEY) } catch { return null }
}

export function setToken(token) {
  localStorage.setItem(TOKEN_KEY, token)
  window.dispatchEvent(new Event('staff:session-changed'))
}

export function removeToken() {
  try {
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(USER_KEY)
  } catch { /* Storage may be blocked. */ }
  window.dispatchEvent(new Event('staff:session-changed'))
}

export function getUserInfo() {
  try {
    const user = JSON.parse(localStorage.getItem(USER_KEY) || 'null')
    return user && typeof user.role === 'string' ? user : null
  } catch { return null }
}

export function setUserInfo(info) {
  localStorage.setItem(USER_KEY, JSON.stringify(info))
  window.dispatchEvent(new Event('staff:session-changed'))
}
