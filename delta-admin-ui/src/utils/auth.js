const TOKEN_KEY = globalThis.__CANGSHUO_INSTANCE__?.adminTokenKey || 'delta_admin_token'
const USER_KEY = globalThis.__CANGSHUO_INSTANCE__?.adminUserKey || 'delta_admin_user'

export function getToken() {
  return localStorage.getItem(TOKEN_KEY)
}

export function setToken(token) {
  localStorage.setItem(TOKEN_KEY, token)
  window.dispatchEvent(new Event('staff:session-changed'))
}

export function removeToken() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
  window.dispatchEvent(new Event('staff:session-changed'))
}

export function getUserInfo() {
  const data = localStorage.getItem(USER_KEY)
  return data ? JSON.parse(data) : null
}

export function setUserInfo(info) {
  localStorage.setItem(USER_KEY, JSON.stringify(info))
  window.dispatchEvent(new Event('staff:session-changed'))
}
