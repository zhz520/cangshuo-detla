import { ref } from 'vue'

export const ACCOUNT_PASSWORD_PATTERN = /^(?=.*[A-Za-z])(?=.*[0-9]).{8,32}$/

export function isValidAccountPassword(value: string): boolean {
  return ACCOUNT_PASSWORD_PATTERN.test(value)
}

const SUPPRESSED_ROUTES = new Set([
  'login',
  'bind-phone',
  'wechat-scan',
  'account-security',
  'wechat-notice',
  'checkout',
  'checkout-cart',
  'checkout-repeat',
  'order-payment',
  'order-batch-payment',
  'maintenance',
])

function storageHost(): string {
  return typeof location !== 'undefined' && location.host ? location.host : 'local'
}

function pendingKey(): string {
  return 'delta-h5:post-login-guide:' + storageHost()
}

function dismissedKey(scope: string): string {
  return 'delta-h5:onboarding-dismissed:' + storageHost() + ':' + scope
}

function readPending(): string {
  try {
    return typeof sessionStorage !== 'undefined' ? sessionStorage.getItem(pendingKey()) || '' : ''
  } catch {
    return ''
  }
}

export const postLoginGuidePending = ref<string>(readPending())

export function isOnboardingDismissed(scope: string): boolean {
  if (!scope || scope === 'current') return false
  try {
    return typeof localStorage !== 'undefined' && localStorage.getItem(dismissedKey(scope)) === '1'
  } catch {
    return false
  }
}

export function markPostLoginGuide(userId?: number | string | null): void {
  const scope = userId != null && String(userId).trim() ? String(userId).trim() : 'current'
  if (isOnboardingDismissed(scope)) {
    clearPostLoginGuide()
    return
  }
  postLoginGuidePending.value = scope
  try {
    if (typeof sessionStorage !== 'undefined') sessionStorage.setItem(pendingKey(), scope)
  } catch {
    // Ignore storage quota/privacy mode failures; reactive ref still handles the current session.
  }
}

export function clearPostLoginGuide(): void {
  postLoginGuidePending.value = ''
  try {
    if (typeof sessionStorage !== 'undefined') sessionStorage.removeItem(pendingKey())
  } catch {
    // Ignore storage failures.
  }
}

export function dismissPostLoginGuide(): void {
  const scope = postLoginGuidePending.value || readPending()
  if (scope && scope !== 'current') {
    try {
      if (typeof localStorage !== 'undefined') localStorage.setItem(dismissedKey(scope), '1')
    } catch {
      // Ignore storage failures.
    }
  }
  clearPostLoginGuide()
}

export type GuideDecision = 'open' | 'consume' | 'wait'

export function shouldOfferPostLoginGuide(input: {
  pendingScope: string
  hasUserToken: boolean
  isUserRole: boolean
  summaryLoaded: boolean
  routeName: string
  needsPassword: boolean
  needsWechatNotice: boolean
}): GuideDecision {
  if (!input.pendingScope || !input.hasUserToken) return 'wait'
  if (!input.isUserRole || SUPPRESSED_ROUTES.has(input.routeName)) return 'wait'
  if (!input.summaryLoaded) return 'wait'
  if (input.needsPassword || input.needsWechatNotice) return 'open'
  return 'consume'
}
