import { beforeEach, describe, expect, it } from 'vitest'
import {
  clearPostLoginGuide,
  dismissPostLoginGuide,
  isOnboardingDismissed,
  isValidAccountPassword,
  markPostLoginGuide,
  postLoginGuidePending,
  ownsPostLoginGuide,
  rotatePostLoginGuideToken,
  shouldOfferPostLoginGuide,
} from '../src/features/account/onboarding'

function createStorage() {
  const map = new Map<string, string>()
  return {
    getItem: (k: string) => map.get(k) ?? null,
    setItem: (k: string, v: string) => { map.set(k, v) },
    removeItem: (k: string) => { map.delete(k) },
    clear: () => { map.clear() },
  }
}

describe('post-login onboarding guide state', () => {
  beforeEach(() => {
    Object.defineProperty(globalThis, 'localStorage', { value: createStorage(), configurable: true })
    Object.defineProperty(globalThis, 'sessionStorage', { value: createStorage(), configurable: true })
    clearPostLoginGuide()
  })

  it('validates account password rules', () => {
    expect(isValidAccountPassword('Delta1234')).toBe(true)
    expect(isValidAccountPassword('12345678')).toBe(false)
    expect(isValidAccountPassword('abcdefgh')).toBe(false)
    expect(isValidAccountPassword('Ab12345')).toBe(false)
  })

  it('remembers skip per userId without blocking a different account', () => {
    markPostLoginGuide('fixture-a', 1001)
    expect(postLoginGuidePending.value).toBe('1001')

    dismissPostLoginGuide()
    expect(postLoginGuidePending.value).toBe('')
    expect(isOnboardingDismissed('1001')).toBe(true)

    markPostLoginGuide('fixture-a', 1001)
    expect(postLoginGuidePending.value).toBe('')

    markPostLoginGuide('fixture-b', 1002)
    expect(postLoginGuidePending.value).toBe('1002')
  })

  it('does not offer another account the current guide, including after rotation', () => {
    markPostLoginGuide('fixture-a', 1001)
    expect(ownsPostLoginGuide('fixture-b')).toBe(false)
    rotatePostLoginGuideToken('fixture-b', 'fixture-other')
    expect(ownsPostLoginGuide('fixture-a')).toBe(true)
    rotatePostLoginGuideToken('fixture-a', 'fixture-rotated')
    expect(ownsPostLoginGuide('fixture-a')).toBe(false)
    expect(ownsPostLoginGuide('fixture-rotated')).toBe(true)
  })

  it('opens only on eligible routes after summary loads, and consumes when nothing is pending', () => {
    const base = {
      pendingScope: '1001',
      hasUserToken: true,
      isUserRole: true,
      summaryLoaded: true,
      routeName: 'account',
      needsPassword: true,
      needsWechatNotice: false,
    }
    expect(shouldOfferPostLoginGuide(base)).toBe('open')
    expect(shouldOfferPostLoginGuide({ ...base, needsPassword: false, needsWechatNotice: true })).toBe('open')
    expect(shouldOfferPostLoginGuide({ ...base, needsPassword: false, needsWechatNotice: false })).toBe('consume')
    expect(shouldOfferPostLoginGuide({ ...base, summaryLoaded: false })).toBe('wait')
    expect(shouldOfferPostLoginGuide({ ...base, routeName: 'login' })).toBe('wait')
    expect(shouldOfferPostLoginGuide({ ...base, routeName: 'checkout' })).toBe('wait')
    expect(shouldOfferPostLoginGuide({ ...base, routeName: 'account-security' })).toBe('wait')
    expect(shouldOfferPostLoginGuide({ ...base, isUserRole: false })).toBe('wait')
    expect(shouldOfferPostLoginGuide({ ...base, pendingScope: '' })).toBe('wait')
  })
})
