import assert from 'node:assert/strict'
import { ok } from './admin-routes-browser-fixture.mjs'

export async function runIdentityReview({ visit, h5, at }) {
  const queue = '/user/identity-review'
  let pending = 1, writes = 0
  const row = () => ({ user_id: 701, nickname: '审核样例', status: pending ? 'PENDING' : 'APPROVED' })
  await visit('identity review: user shortcut, manual queue, pending badges and decision', {
    override: ({ pathname, method, req }) => {
      if (pathname === '/cs/permissions') return ok(['user.read', 'user.manage'])
      assert.notEqual(pathname, '/admin/platform/features', 'a reviewer does not need access to the feature market')
      if (pathname === '/workbench/summary') return ok({ unread: 0, pendingIdentityReviewCount: pending,
        categories: [{ kind: 'IDENTITY', pending, unread: 0 }] })
      if (pathname === '/admin/identity/applications') {
        assert.equal(new URL(req.url()).searchParams.get('status'), 'PENDING')
        return ok(pending ? [row()] : [])
      }
      if (pathname === '/admin/identity/applications/701') {
        if (method === 'GET') return ok(row())
        assert.equal(method, 'PUT')
        assert.equal(req.postDataJSON().approved, true)
        pending = 0
        writes++
        return ok(null)
      }
    }
  }, async page => {
    await page.goto(at(h5 ? '/dashboard' : '/user/list'))
    const top = page.locator(h5 ? '.h5-bottom-nav button[aria-label^="待办"] .nav-unread' : '.task-badge')
    await top.waitFor()
    assert.equal(await top.innerText(), '1')
    if (h5) {
      await page.goto(at('/modules'))
      const group = page.locator('main section').filter({ has: page.getByRole('heading', { name: /用户与隐私/ }) })
      await group.getByLabel('有待办提醒').waitFor()
      await group.getByRole('link', { name: /实名审核/ }).getByText('1', {exact:true}).waitFor()
      await group.getByRole('link', { name: '用户列表' }).click()
    } else {
      const group = page.locator('.el-sub-menu').filter({ has: page.locator('.el-sub-menu__title', { hasText: '用户与隐私' }) })
      await group.locator('.el-sub-menu__title .nav-dot').waitFor()
      await group.getByRole('menuitem', { name: /实名审核/ }).locator('.nav-dot').waitFor()
    }
    await page.getByRole('button', { name: '实名审核', exact: true }).click()
    await page.waitForURL(at(queue))
    await page.getByRole('button', { name: '审核', exact: true }).click()
    const dialog = page.getByRole('dialog', { name: /实名审核/ })
    await dialog.getByRole('button', { name: '确认审核' }).click()
    await dialog.getByText('已通过', { exact: true }).waitFor()
    await top.waitFor({ state: 'detached', timeout: 5000 })
    assert.equal(writes, 1)
    await page.keyboard.press('Escape')
    await page.getByText('暂无实名认证申请', { exact: true }).waitFor()
    if (!h5) assert.equal(await page.locator('.admin-navigation .nav-dot').count(), 0)
  })
  for (const [scope, options] of [
    ['role', { auth: 'cs' }], ['grant', { scenario: 'permission-denied' }], ['feature', { scenario: 'feature-denied' }]
  ]) {
    await visit('identity review: direct link denied by ' + scope, {
      ...options, override: ({ pathname }) => {
        assert.ok(!pathname.startsWith('/admin/identity/applications'), 'blocked route must not request private records')
      }
    }, async page => {
      await page.goto(at(queue + '?taskId=701'))
      await page.waitForURL(at('/403'))
    })
  }
}
