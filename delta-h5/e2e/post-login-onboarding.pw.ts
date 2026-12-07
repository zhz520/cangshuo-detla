import { expect, type Page } from '@playwright/test'
import { fixtureApi, test } from './apiFixture'
import { captcha } from './fixtures/captcha'

async function setupOnboardingFixture(page: Page) {
  const state = {
    needsPassword: true,
    needsWechatNotice: true,
    activeToken: 'token-initial',
    passwordChanges: 0,
    summaryTokens: [] as string[],
  }

  await page.routeWebSocket('**/ws/chat', ws => ws.onMessage(raw => {
    const p = JSON.parse(String(raw))
    if (p.type === 'ping') { ws.send('{"type":"pong"}'); return }
    ws.send('{"type":"auth","success":true}')
  }))

  await fixtureApi(page, async route => {
    const req = route.request()
    const url = new URL(req.url())
    const path = url.pathname.slice(4)
    const ok = (data: unknown) => route.fulfill({ json: { code: 200, data } })

    if (path === '/system/config/site') return ok({ age_confirmation_enabled: 'false' })
    if (path === '/system/config/theme') return ok({ id: 'default' })
    if (path === '/user/auth/login-policy') {
      return ok({ available: true, primaryMethod: 'PHONE', phoneEnabled: true, passwordEnabled: true })
    }
    if (path === '/user/auth/captcha') return ok({ captchaId: 'cap-1', image: captcha })
    if (path === '/user/auth/sms-code') return ok({ requestId: 'sms-1', retryAfter: 60 })
    if (path === '/user/auth/h5-login') {
      return ok({ token: state.activeToken, userId: 5201, nickname: '新注册玩家', phoneBound: true })
    }
    if (path === '/user/auth/account-password' && req.method() === 'PUT') {
      expect(req.headers().authorization).toBe('Bearer ' + state.activeToken)
      const body = req.postDataJSON()
      expect(body).toEqual({ currentPassword: '', password: 'Delta2026', confirmation: 'Delta2026' })
      state.passwordChanges += 1
      state.needsPassword = false
      state.activeToken = 'token-rotated'
      return ok({ token: state.activeToken, userId: 5201, nickname: '新注册玩家', phoneBound: true })
    }
    if (path === '/user/auth/wechat/security') {
      return ok({
        phone: '138****5201',
        phoneBound: true,
        wechatBound: false,
        wechatAvailable: false,
        passwordSet: !state.needsPassword,
        passwordLoginEnabled: true,
      })
    }
    if (path === '/common/wechat/binding') {
      return ok({
        licensed: true,
        enabled: true,
        bound: !state.needsWechatNotice,
        templateReady: true,
        accountName: '测试服务号',
        readyScenarios: ['order_status'],
      })
    }
    if (path === '/user/profile') return ok({ id: 5201, nickname: '新注册玩家' })
    if (path === '/user/wallet') return ok({ balance: '0.00' })
    if (path === '/user/membership') return ok({ enabled: false })
    if (path === '/player/apply/status') return ok({ registered: false })
    if (path === '/workbench/summary') {
      state.summaryTokens.push(req.headers().authorization || '')
      const categories = [
        { kind: 'PAY', pending: 0, unread: 0 },
        { kind: 'CONFIRM', pending: 0, unread: 0 },
        { kind: 'SET_PASSWORD', pending: state.needsPassword ? 1 : 0, unread: state.needsPassword ? 1 : 0 },
        { kind: 'BIND_WECHAT_NOTICE', pending: state.needsWechatNotice ? 1 : 0, unread: state.needsWechatNotice ? 1 : 0 },
      ]
      return ok({ systemUnread: 0, chatUnread: 0, categories })
    }
    if (path === '/workbench/tasks') {
      const tasks = []
      if (state.needsPassword) {
        tasks.push({
          kind: 'SET_PASSWORD',
          id: 'password',
          version: 'unset',
          title: '设置登录密码',
          reference: '设置密码后可使用手机号和密码登录',
          unread: true,
          urgent: false,
        })
      }
      if (state.needsWechatNotice) {
        tasks.push({
          kind: 'BIND_WECHAT_NOTICE',
          id: 'wechat-notice',
          version: 'unbound',
          title: '绑定微信通知',
          reference: '绑定公众号及时接收订单进度与消息通知',
          unread: true,
          urgent: false,
        })
      }
      return ok({ tasks, hasMore: false })
    }
    return ok({})
  })

  return state
}

async function loginByPhone(page: Page) {
  await page.goto('/login?redirect=/account')
  await page.getByRole('checkbox').check()
  await page.getByLabel('手机号', { exact: true }).fill('13800005201')
  await page.getByLabel('图形验证码', { exact: true }).fill('123456')
  await page.getByRole('button', { name: '获取验证码' }).click()
  await page.getByLabel('短信验证码', { exact: true }).fill('123456')
  await page.getByRole('button', { name: '继续', exact: true }).click()
  await expect(page).toHaveURL(/\/account$/)
}

test('新用户登录后弹出引导，可跳过且未完成项保留在待办中', async ({ page }) => {
  await setupOnboardingFixture(page)
  await loginByPhone(page)

  const dialog = page.getByRole('dialog', { name: '完善账号设置' })
  await expect(dialog).toBeVisible()
  await expect(dialog.getByText('设置登录密码')).toBeVisible()
  await expect(dialog.getByText('绑定微信通知')).toBeVisible()

  await dialog.getByRole('button', { name: '暂不设置，跳过' }).click()
  await expect(dialog).toBeHidden()

  const todoLink = page.getByRole('link', { name: /待办事项/ })
  await expect(todoLink.locator('.badge-count')).toHaveText('2')
  await todoLink.click()
  await expect(page).toHaveURL(/\/work\/tasks$/)
  await expect(page.getByRole('heading', { name: '设置登录密码' })).toBeVisible()
  await expect(page.getByRole('heading', { name: '绑定微信通知' })).toBeVisible()

  await page.locator('.task-row', { hasText: '设置登录密码' }).getByRole('link', { name: '去处理' }).click()
  await expect(page).toHaveURL(/\/account\/security\?setup=password$/)
  await expect(page.getByRole('button', { name: '保存密码' })).toBeVisible()

  // Same user re-logging in after skipping does not get interrupted again, while pending tasks remain in 待办.
  await page.evaluate(() => localStorage.removeItem('delta-h5:session:' + location.host + ':user'))
  await loginByPhone(page)
  await expect(page.getByRole('link', { name: /待办事项/ }).locator('.badge-count')).toHaveText('2')
  await expect(page.getByRole('dialog', { name: '完善账号设置' })).toHaveCount(0)
})

test('引导弹窗内设置密码立即轮换凭据并清除密码待办，随后可跳转微信通知绑定', async ({ page }) => {
  const state = await setupOnboardingFixture(page)
  await loginByPhone(page)

  const dialog = page.getByRole('dialog', { name: '完善账号设置' })
  await expect(dialog).toBeVisible()
  await dialog.getByLabel('新密码').fill('Delta2026')
  await dialog.getByLabel('确认密码').fill('Delta2026')
  await dialog.getByRole('button', { name: '保存密码' }).click()

  await expect(dialog.getByText('已设置')).toBeVisible()
  expect(state.passwordChanges).toBe(1)
  expect(await page.evaluate(() => localStorage.getItem('delta-h5:session:' + location.host + ':user'))).toBe('token-rotated')
  await expect(page.getByRole('link', { name: /待办事项/ }).locator('.badge-count')).toHaveText('1')

  expect(state.summaryTokens.filter(t => t === 'Bearer token-rotated')).toHaveLength(1)

  await dialog.getByRole('button', { name: '去绑定' }).click()
  await expect(page).toHaveURL(/\/account\/wechat-notifications$/)
  await expect(page.getByText('测试服务号')).toBeVisible()
})
