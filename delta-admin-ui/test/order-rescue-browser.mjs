import assert from 'node:assert/strict'
import { resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { assertResolvedComponents, ok, session, origin, serveDist } from './admin-routes-browser-fixture.mjs'

const moduleId = process.env.QA_PLAYWRIGHT_MODULE
const { chromium } = await import(moduleId ? pathToFileURL(moduleId).href : 'playwright')
const stop = await serveDist(resolve(process.argv[2] || fileURLToPath(new URL('../dist', import.meta.url))))
const browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE })
try {
  for (const { auth, h5 } of [{ auth: 'admin', h5: false }, { auth: 'cs', h5: true }]) {
    const root = '/' + auth + '/order'
    const rows = [
      { id: 171, status: 'ASSIGNED', playerId: 41, designatedPlayerId: 41 },
      { id: 172, status: 'WAITING_TEAMMATE', playerId: 42, requiredPlayerCount: 2 },
      { id: 173, status: 'REVIEWED', settled: 1 },
      { id: 174, status: 'COMPLETED', playerId: 42, staffActionBlocks: 'CLAIM', exceptionCodes: 'REFUND_HOLD' }
    ].map(row => ({ amount: '150.00', userId: 810, csId: null, orderNo: 'RESCUE-' + row.id,
      productName: '测试代练', staffActionBlocks: '', settled: 0, ...row }))
    const requests = []
    const roster = []
    const player = { id: 43, nickname: '候选打手三', levelId: 2, activeOrders: 0, levelName: '目标等级' }
    const candidates = { maxConcurrent: 3, players: { total: 1, records: [player] } }
    const { page, ctx, issues } = await session(browser, { auth, h5, override: ({ pathname, method, req }) => {
      if (pathname === root + '/list' && method === 'GET') return ok({ records: rows, total: rows.length })
      if (pathname === '/cs/routing/staff' && method === 'GET') return ok([])
      const row = rows.find(x => pathname === root + '/' + x.id || pathname.startsWith(root + '/' + x.id + '/'))
      if (!row) return
      const action = pathname.slice((root + '/' + row.id).length)
      if (method === 'GET') {
        if (!action) return ok(row)
        if (action === '/progress') return ok([])
        if (action === '/teammates') return ok(row.id === 172 ? roster : [])
        if (action.endsWith('/candidates')) return ok(candidates)
      }
      requests.push({ action, id: row.id, body: req.postData() ? req.postDataJSON() : null })
      if (method === 'POST' && action === '/assign/43') {
        row.playerId = 43; row.designatedPlayerId = null
        return ok(null)
      }
      if (method === 'POST' && action === '/assign/release') {
        row.status = 'PAID'; row.playerId = null; row.designatedPlayerId = null
        return ok(null)
      }
      if (method === 'POST' && action === '/teammates/direct') {
        roster.push({ id: 18, playerId: 43, nickname: player.nickname, status: 'ACCEPTED', splitType: 'FIFTY_FIFTY' })
        return ok(null)
      }
      if (method === 'POST' && action === '/refund') {
        row.staffActionBlocks = 'CLAIM'
        return ok({ id: 91, status: 'REQUESTED' })
      }
    } })
    await page.goto(origin + (h5 ? '/h5' : '') + '/order/list')
    const row = id => page.locator('tbody tr').filter({ hasText: 'RESCUE-' + id })
    const button = (loc, name) => loc.getByRole('button', { name, exact: true })
    await row(171).waitFor()
    assert.equal(await button(row(174), '发起退款').count(), 0)
    assert.equal(await button(row(173), '发起退款').count(), 1)
    assert.equal(await button(row(172), '发起退款').count(), 1)
    await button(row(171), '重新指派').click()
    const picker = page.getByRole('dialog', { name: '重新指派打手' })
    await button(picker, '选择').click()
    let confirm = page.getByRole('dialog', { name: '改派确认' })
    await button(confirm, '取消').click()
    assert.equal(requests.length, 0, 'cancel must not submit')
    await button(picker, '选择').click()
    confirm = page.getByRole('dialog', { name: '改派确认' })
    await button(confirm, '确认改派').click()
    await picker.waitFor({ state: 'hidden' })
    assert.deepEqual(requests.at(-1), { action: '/assign/43', id: 171, body: null })
    await button(row(171), '撤回指派').click()
    const release = page.getByRole('dialog', { name: '撤回指派' })
    await release.locator('textarea').fill('候选打手临时离线')
    await button(release, '确认撤回').click()
    await button(row(171), '撤回指派').waitFor({ state: 'hidden' })
    assert.deepEqual(requests.at(-1), { action: '/assign/release', id: 171, body: {
      expectedPlayerId: 43, expectedDesignatedPlayerId: null, reason: '候选打手临时离线'
    } })
    await button(row(172), '详情').click()
    const details = page.getByRole('dialog', { name: '订单详情' })
    await details.getByRole('heading', { name: '协同管理' }).waitFor()
    await button(details, '邀请队友').click()
    const team = page.getByRole('dialog', { name: '添加协同打手' })
    await team.locator('label').filter({ hasText: '直接入队' }).click()
    await team.getByRole('combobox').first().click()
    await page.getByRole('option', { name: /候选打手三/ }).click()
    await button(team, '确认直接入队').click()
    await team.waitFor({ state: 'hidden' })
    await details.getByText(player.nickname, { exact: true }).waitFor()
    assert.equal(requests.at(-1).action, '/teammates/direct')
    assert.equal(requests.at(-1).body.inviteePlayerId, 43)
    await button(details, '发起退款').click()
    const refund = page.getByRole('dialog', { name: '发起退款确认' })
    await refund.getByText(/不会立即打款/).waitFor()
    await button(refund, '确定').click()
    await button(details, '发起退款').waitFor({ state: 'hidden' })
    assert.deepEqual(requests.at(-1), { action: '/refund', id: 172, body: null })
    await assertResolvedComponents(page)
    assert.deepEqual([...issues], [], auth + ' ' + (h5 ? 'H5' : 'desktop'))
    await ctx.close()
    console.log('PASS order rescue', auth, h5 ? 'H5' : 'desktop')
  }
} finally {
  await browser.close()
  await stop()
}
