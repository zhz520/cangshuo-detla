import { describe, expect, it } from 'vitest'
import { legacyDestination, safeReturn } from '../src/app/legacy'
import { wechatAuthorizeUrl } from '../src/features/account/wechat'
import { isPaidOrder, mobileH5Url, paymentChannel } from '../src/features/order/payment'
import { positiveId } from '../src/integrations/http'
import inventory from '../../contracts/h5-route-migration.json'
import { legacyExample } from '../scripts/legacy-link-fixture'

describe('legacy migration', () => {
  it('maps all locally implemented inventory entries to their declared target', () => {
    for (const row of inventory.filter(item => item.status === 'local')) {
      const target = row.target!
      expect(legacyDestination('/', '', '#' + legacyExample(row.legacy,target,'12')))
        .toBe(target.replace(':id', '12'))
    }
  })
  it('preserves OAuth query before and after the hash', () => {
    expect(legacyDestination('/', '?code=f&state=s', '#/pages/wechat/binding?role=player&code=wrong'))
      .toBe('/account/wechat-notifications?code=f&state=s&role=player')
  })
  it('preserves deep links and strips untrusted payment amount', () => {
    expect(legacyDestination('/', '', '#/pages/order/pay?orderId=42&amount=0.01')).toBe('/orders/42/pay')
    expect(legacyDestination('/', '', '#/pages/product/detail?id=9')).toBe('/products/9')
    expect(legacyDestination('/', '', '#/pages/player/detail?id=9')).toBe('/players/9')
  })
  it('refuses unknown routes and invalid IDs', () => {
    expect(legacyDestination('/', '', '#/pages/order/detail?id=%2F%2Fother.test')).toBe('/unavailable')
    expect(legacyDestination('/', '', '#/pages-player/unknown/index')).toBe('/unavailable')
    expect(() => positiveId('../42')).toThrow()
  })
  it('keeps the player withdrawal and team links scoped to their paths', () => {
    expect(legacyDestination('/', '', '#/pages-player/withdraw/index')).toBe('/work/player/withdraw')
    expect(legacyDestination('/', '', '#/pages-player/invite/teammate?orderId=12&replacedTeammateId=8')).toBe('/work/player/orders/12/invite?replace=8')
    expect(legacyDestination('/', '', '#/pages-player/order/detail?id=..')).toBe('/unavailable')
  })
  it('allows the personal home login return without its transient credentials', () => {
    expect(safeReturn('/account/home?token=fixture&code=fixture&tab=summary#fragment')).toBe('/account/home?tab=summary')
    expect(safeReturn('/account/home/other')).toBe('/')
    expect(safeReturn('/users/9007199254740993?token=fixture&tab=summary')).toBe('/users/9007199254740993?tab=summary')
    expect(safeReturn('/users/012')).toBe('/')
    expect(safeReturn('/users/12/settings')).toBe('/')
    expect(safeReturn('//external.test/account/home')).toBe('/')
  })
  it('never returns to an external route or leaks a ticket', () => {
    expect(safeReturn('//external.test/a')).toBe('/')
    expect(safeReturn('/\\external.test')).toBe('/')
    expect(safeReturn('/orders/42?wechat_ticket=secret&tab=detail')).toBe('/orders/42?tab=detail')
  })
})
describe('official WeChat integration boundaries', () => {
  it('requires the provider authorization endpoint', () => {
    expect(wechatAuthorizeUrl('https://open.weixin.qq.com/connect/oauth2/authorize?state=s')).toContain('state=s')
    expect(() => wechatAuthorizeUrl('https://open.weixin.qq.com.example.org/connect/oauth2/authorize')).toThrow()
    expect(() => wechatAuthorizeUrl('https://open.weixin.qq.com/other')).toThrow()
  })
  it('prioritizes official app for real mobile WeChat, uses QR elsewhere', () => {
    const config = { wx_pay_enabled:'true', wx_pay_official_enabled:'true', wx_pay_h5_enabled:'true' }
    expect(paymentChannel(config, 'iPhone MicroMessenger/8')).toBe('official')
    expect(paymentChannel(config, 'Android Chrome')).toBe('qr')
    expect(paymentChannel(config, 'Windows MicroMessenger')).toBe('qr')
  })
  it('honors the server switches and separates H5 merchant payment', () => {
    expect(paymentChannel({ wx_pay_enabled:'false', wx_pay_official_enabled:'true' }, 'iPhone')).toBeUndefined()
    expect(paymentChannel({ wx_pay_enabled:'true', wx_pay_h5_enabled:'true' }, 'Android')).toBe('h5')
    expect(paymentChannel({ wx_pay_enabled:'true', wx_pay_h5_enabled:'true' }, 'Android MicroMessenger')).toBeUndefined()
  })
  it('accepts only scoped callback results, never a cancelled order as paid', () => {
    expect(isPaidOrder('PAID')).toBe(true)
    expect(isPaidOrder('CANCELLED')).toBe(false)
    expect(isPaidOrder('UNKNOWN')).toBe(false)
    expect(() => mobileH5Url('https://wx.tenpay.com.attacker.test/pay', new URL('https://store.test/orders/42'))).toThrow()
    expect(new URL(mobileH5Url('https://wx.tenpay.com/pay?prepay=x', new URL('https://store.test/orders/42'))).searchParams.get('redirect_url'))
      .toBe('https://store.test/orders/42')
  })
})
