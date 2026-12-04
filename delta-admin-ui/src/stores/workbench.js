import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import { workbenchBadges } from '@/utils/workbench-links'
import { getWorkbenchSummary } from '@/api/workbench'
import { getToken, getUserInfo } from '@/utils/auth'
import { can, isDemoSession, permissionFor, staffGrants } from '@/utils/staff-permissions'
import { enabledPlatformFeatures, platformFeatureAllowed, platformFeatureError } from '@/utils/platform-feature-visibility'
import { sameStaffSession } from '@/utils/staff-session'

export const useWorkbenchStore = defineStore('workbench', () => {
  const summary = ref(null)
  const error = ref('')
  const loading = ref(false)
  let timer
  let queued
  let pending
  let epoch = 0
  let ownerToken = '', owner = ''

  function reset() {
    epoch++
    clearTimeout(queued)
    pending = null
    summary.value = null
    error.value = ''
    loading.value = false
  }

  // 同一会话续期保留当前工作台；人员、角色或会话归属变化时使旧待办与在途响应失效。
  function syncOwner() {
    const token = getToken() || '', info = getUserInfo()
    const identity = JSON.stringify([info?.adminId, info?.role])
    const changed = owner !== identity || (ownerToken !== token && !sameStaffSession(ownerToken, token))
    if (changed) reset()
    owner = identity
    ownerToken = token
    return changed
  }

  function sessionChanged(event) {
    if (!syncOwner()) return
    // Another tab replaced this shell's identity. Re-bootstrap router, grants and feature gates together.
    if (event.type === 'storage') { window.location.reload(); return }
    if (timer && getToken() && !isDemoSession()) changed()
  }

  // 工作台摘要只用于当前会话；演示账号或不可见页面不发起刷新。
  function refresh() {
    syncOwner()
    const token = getToken()
    if (!token || document.hidden || isDemoSession()) return Promise.resolve()
    if (pending) return pending
    const currentEpoch = epoch
    loading.value = true
    pending = getWorkbenchSummary()
      .then(res => {
        if (currentEpoch !== epoch || !sameStaffSession(token, getToken())) return
        summary.value = res.data
        error.value = ''
      })
      .catch(failure => {
        if (currentEpoch !== epoch || !sameStaffSession(token, getToken())) return
        if ([401, 403].includes(failure?.code || failure?.response?.status)) summary.value = null
        error.value = '待办刷新失败'
      })
      .finally(() => {
        if (currentEpoch !== epoch) return
        loading.value = false
        pending = null
      })
    return pending
  }

  function changed() {
    const version = epoch
    clearTimeout(queued)
    queued = setTimeout(async () => {
      if (pending) await pending
      if (version === epoch) refresh()
    }, 0)
  }

  function onVisibility() {
    if (!document.hidden) refresh()
  }

  function afterWrite() {
    // A successful write advances the HTTP client's read generation. Do not wait for (or apply)
    // a slow pre-write summary; keep the last confirmed count until the fresh read arrives.
    epoch++
    pending = null
    changed()
  }

  function start() {
    if (timer) return
    refresh()
    timer = setInterval(refresh, 20000)
    document.addEventListener('visibilitychange', onVisibility)
    window.addEventListener('focus', onVisibility)
    window.addEventListener('storage', sessionChanged)
    window.addEventListener('staff:session-changed', sessionChanged)
    window.addEventListener('staff:queue-changed', afterWrite)
  }

  function stop() {
    reset()
    clearInterval(timer)
    clearTimeout(queued)
    timer = queued = pending = null
    document.removeEventListener('visibilitychange', onVisibility)
    window.removeEventListener('focus', onVisibility)
    window.removeEventListener('storage', sessionChanged)
    window.removeEventListener('staff:session-changed', sessionChanged)
    window.removeEventListener('staff:queue-changed', afterWrite)
  }

  watch(() => staffGrants.value.slice().sort().join(','), () => {
    reset()
    if (timer) changed()
  }, { flush: 'sync' })

  // Publish the first total and its leaf badges together. A null entitlement set
  // means "not read" (not "disabled"); racing it with the summary drops IDENTITY.
  const badgeState = computed(() => {
    if (!summary.value) return error.value ? 'error' : 'loading'
    if (getUserInfo()?.role === 'admin' && can('user.manage') &&
        summary.value.categories?.some(item => item.kind === 'IDENTITY')) {
      if (platformFeatureError.value) return 'error'
      if (!enabledPlatformFeatures.value) return 'loading'
    }
    return 'ready'
  })
  const badges = computed(() => badgeState.value !== 'ready' || isDemoSession()
    ? { top: null, menu: {} } : workbenchBadges(summary.value, path => {
    if (path === '/user/identity-review') return getUserInfo()?.role === 'admin' && can('user.manage') && platformFeatureAllowed('identity_verification')
    if (['/withdraw', '/grab-risk', '/privacy-requests', '/platform/updates'].includes(path) && getUserInfo()?.role !== 'admin') return false
    const grant = { '/grab-risk': 'system.manage', '/privacy-requests': 'user.manage', '/material-review': 'media.review' }[path] || permissionFor(path)
    return !grant || can(grant)
  }))
  return { summary, badges, badgeState, error, loading, refresh, changed, start, stop }
})
