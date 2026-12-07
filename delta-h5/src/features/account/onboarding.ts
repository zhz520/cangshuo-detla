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
  'wallet-recharge',
  'maintenance',
])

function storageHost(): string {
  return typeof location !== 'undefined' && location.host ? location.host : 'local'
}

function dismissedKey(scope: string): string {
  return 'delta-h5:onboarding-dismissed:' + storageHost() + ':' + scope
}

// An outstanding invitation belongs only to the login that just completed.
// Do not restore it from storage after a reload or reuse it on account switch.
export const postLoginGuidePending = ref('')
const guideToken = ref('')

export function ownsPostLoginGuide(token: string): boolean {
  return !!token && token === guideToken.value
}

export function rotatePostLoginGuideToken(previous: string, next: string): void {
  if (ownsPostLoginGuide(previous)) guideToken.value = next
}

export function allowPostLoginGuideRoute(name: string): boolean {
  return !SUPPRESSED_ROUTES.has(name)
}

export function isOnboardingDismissed(scope: string): boolean {
  if (!scope || scope === 'current') return false
  try {
    return typeof localStorage !== 'undefined' && localStorage.getItem(dismissedKey(scope)) === '1'
  } catch {
    return false
  }
}

export function markPostLoginGuide(token: string, userId?: number | string | null): void {
  const scope = userId != null && String(userId).trim() ? String(userId).trim() : 'current'
  if (isOnboardingDismissed(scope)) {
    clearPostLoginGuide()
    return
  }
  guideToken.value = token
  postLoginGuidePending.value = scope
}

export function clearPostLoginGuide(): void {
  guideToken.value = ''
  postLoginGuidePending.value = ''
}

export function dismissPostLoginGuide(): void {
  const scope = postLoginGuidePending.value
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
  if (!input.isUserRole || !allowPostLoginGuideRoute(input.routeName)) return 'wait'
  if (!input.summaryLoaded) return 'wait'
  if (input.needsPassword || input.needsWechatNotice) return 'open'
  return 'consume'
}
