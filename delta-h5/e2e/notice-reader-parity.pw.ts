import { expect, test as base, type Locator, type Page } from '@playwright/test'
import { installNoticeReplies } from './fixtures/overlayCases'
declare global { interface Window { __noticeMark(): Promise<void> } }

// Default: local production bundle + explicit public API fixtures. Opt in to
// real read-only data only on a loopback test site; never a production host.
const target = process.env.DELTA_NOTICE_E2E_ORIGIN
const noticeChunk = (u:URL) => /\/assets\/noticeContent-[\w-]+\.js$|\/shared\/noticeContent\.ts$/.test(u.pathname)
const origin = target ? new URL(target) : undefined
if (origin && (!['127.0.0.1','[::1]','localhost'].includes(origin.hostname) ||
    !['http:','https:'].includes(origin.protocol) || origin.username || origin.password || origin.href !== origin.origin + '/'))
  throw new Error('DELTA_NOTICE_E2E_ORIGIN must be a local isolated origin, without credentials or path')
const test = base.extend({
  page: async ({ page, context, baseURL }, use) => {
    let writes = 0
    await context.route('**/*', route => {
      const r = route.request()
      if (r.method() !== 'GET' && r.method() !== 'HEAD') { writes++; return route.abort() }
      if (new URL(r.url()).origin !== (origin?.origin ?? baseURL) || r.headers().authorization) return route.abort()
      return route.continue()
    })
    if(!origin)await installNoticeReplies(page)
    await use(page)
    expect(writes, '公告阅读不应发起业务写入').toBe(0)
  },
})
test.use({ ...(origin && { baseURL: origin.origin }), storageState: { cookies: [], origins: [] },
  serviceWorkers: 'block', screenshot: 'off', trace: 'off', video: 'off' })
test.describe.configure({ timeout: 60000 })

const inbox = '/inbox?section=announcements'
const activePath = '/api/system/notice/active'
const bootstrap = (u: URL) => u.pathname === '/api/public/bootstrap' && !u.search
type Notice = { id: number|string; updatedAt?: string; createdAt?: string; popupDisplay?: number }
const revision = (r: Notice) => String(r.id) + ':' + (r.updatedAt ?? r.createdAt ?? '')
const seen = (page: Page): Promise<string[]> => page.evaluate(() => JSON.parse(localStorage.getItem('delta-h5:notice-seen:' + location.host) ?? '[]'))
const detail = (p: Page) => p.locator('dialog:modal[data-presentation=center].notice-modal')
const sheet = (p: Page) => p.getByRole('dialog', { name: '平台公告', exact: true })
const entry = (p: Page) => p.getByRole('link', { name: /平台公告/ })
const rows = (p: Page) => p.locator('.notice-list-row')
const frame = (p: Page) => p.evaluate(() => new Promise<void>(done => requestAnimationFrame(() => requestAnimationFrame(() => done()))))
// Count calls, not just distinct values: writing the same revision twice
// would otherwise pass a storage-state assertion. Never alter/read the value.
async function observeMarks(p: Page) {
  let count = 0
  await p.exposeFunction('__noticeMark', () => { count++ })
  await p.addInitScript(() => {
    const write = Storage.prototype.setItem
    Storage.prototype.setItem = function(key, value) {
      write.call(this, key, value)
      if (this === localStorage && key === 'delta-h5:notice-seen:' + location.host)
        void window.__noticeMark()
    }
  })
  return () => count
}

async function visit(p: Page, path: string) {
  await p.goto(path, { waitUntil: 'domcontentloaded' })
  if(origin || process.env.DELTA_E2E_DIST==='1')
    await expect(p.locator('script[type=module][src^="/assets/index-"][src$=".js"]'), '应有唯一的生产应用入口，不把早期策略脚本算作应用').toHaveCount(1)
  const accept = p.getByRole('button', { name: '已满 18 岁', exact: true })
  const shell = p.locator('.shell')
  await expect(accept.or(shell)).toBeVisible()
  if (await accept.isVisible()) await accept.click()
  await expect(shell).toBeVisible()
}
async function notices(p: Page, path: string): Promise<Notice[]> {
  const [response] = await Promise.all([p.waitForResponse(r => new URL(r.url()).pathname === activePath), visit(p, path)])
  expect(response.ok() && response.headers()['content-type']?.includes('application/json'), '静态壳必须接真实公开 API').toBeTruthy()
  const envelope = await response.json()
  expect(envelope.code).toBe(200)
  expect(Array.isArray(envelope.data) && envelope.data.length > 0, '没有已发布公告，无法验收阅读器').toBe(true)
  return envelope.data
}
// Delay only timing, then pass the original request through unchanged.
async function hold(p: Page, url: (u: URL) => boolean) {
  let release!: () => void, requested!: () => void
  const gate = new Promise<void>(r => { release = r }), started = new Promise<void>(r => { requested = r })
  await p.route(url, async r => { requested(); await gate; await r.fallback() })
  return { release, started }
}
async function article(d: Locator, i: number, n: number) {
  await expect(d.locator('.notice-kicker [role=status]')).toHaveText((i+1) + ' / ' + n)
  await expect(d.locator('.notice-title')).toBeFocused()
  await expect(d.locator('.notice-body .rich-text')).toBeAttached()
  if (n > 1) {
    await expect(d.getByRole('button', { name: '上一则公告' })).toHaveJSProperty('disabled', i === 0)
    await expect(d.getByRole('button', { name: '下一则公告' })).toHaveJSProperty('disabled', i === n-1)
  }
}
async function measure(d: Locator) {
  return d.evaluate(async el => {
    await new Promise<void>(done => requestAnimationFrame(() => done()))
    await Promise.all(el.getAnimations().map(a => a.finished))
    const rect = (s: string) => el.querySelector(s)!.getBoundingClientRect()
    const box = el.getBoundingClientRect(), body = el.querySelector<HTMLElement>('.notice-body')!
    const title = rect('.notice-title'), footer = rect('footer'), button = rect('.notice-confirm')
    const padding = getComputedStyle(el.querySelector('footer')!)
    const width = footer.width - parseFloat(padding.paddingLeft) - parseFloat(padding.paddingRight)
    return { w: box.width, h: box.height, x: box.x, y: box.y, title: title.top, footer: footer.top,
      overflow: body.scrollHeight - body.clientHeight, body: body.clientHeight,
      reachable: title.top >= box.top && footer.bottom <= box.bottom + 1 && button.height >= 44 &&
        Math.abs(button.width - width) < 1 && button.top >= footer.top && button.bottom <= box.bottom + 1 }
  })
}
async function scrollAndTurn(p: Page, i: number, count: number) {
  const d = detail(p), b = d.locator('.notice-body'), before = await measure(d)
  await b.evaluate(el => { el.scrollTop = el.scrollHeight })
  await expect.poll(() => b.evaluate(el => el.scrollTop)).toBeGreaterThan(0)
  const after = await measure(d)
  expect(after.title).toBeCloseTo(before.title, 0); expect(after.footer).toBeCloseTo(before.footer, 0)
  const forward = i < count - 1, next = forward ? i + 1 : i - 1
  await d.getByRole('button', { name: forward ? '下一则公告' : '上一则公告' }).click()
  await article(d, next, count)
  await d.getByRole('button', { name: forward ? '上一则公告' : '下一则公告' }).click()
  await article(d, i, count)
  expect(await b.evaluate(el => el.scrollTop)).toBe(0)
}

for (const [w,h,reduce] of [[320,680,true],[390,844,false],[568,280,true]] as const) {
  test('双入口尺寸、长短文、标题底栏和翻页 · ' + w + '×' + h, async ({ page }) => {
    await page.setViewportSize({ width: w, height: h })
    await page.emulateMedia({ reducedMotion: reduce ? 'reduce' : 'no-preference' })
    const items = await notices(page, inbox), d = detail(page)
    expect(items.length, '需要两条实际公告来验收翻页').toBeGreaterThan(1)
    const samples = new Map<'long'|'short', { i: number; box: Awaited<ReturnType<typeof measure>>; markup: string }>()
    for (let i=0; i<items.length && samples.size < 2; i++) {
      await rows(page).nth(i).click(); await article(d, i, items.length)
      const box = await measure(d), kind = box.overflow > 1 ? 'long' : 'short'
      if (!samples.has(kind) && (kind === 'long' || box.h < h * .70 - 1)) {
        samples.set(kind, { i, box, markup: await d.locator('.rich-text').innerHTML() })
        if (kind === 'long') await scrollAndTurn(page, i, items.length)
      }
      await d.getByRole('button', { name: '关闭' }).click()
      await expect(rows(page).nth(i)).toBeFocused()
    }
    expect(samples.size, '此视口须具备一条实际溢出和一条可完整容纳的公告；不造长短文').toBe(2)
    expect(await seen(page)).toHaveLength(0)
    const home = await notices(page, '/')
    expect(home.map(revision).join('|') === items.map(revision).join('|'), '两次真实读取间公告集合已变化').toBe(true)
    if (home.some(r => Number(r.popupDisplay) === 1)) await d.getByRole('button', { name: '我知道了' }).click()
    for (const [kind, { i, box, markup }] of samples) {
      await entry(page).click(); await sheet(page).locator('[data-row]').nth(i).click()
      await article(d, i, items.length)
      const actual = await measure(d)
      expect(actual.reachable && actual.body > 0).toBe(true)
      expect(actual.w).toBeCloseTo(Math.min(w * .82, 476), 0)
      expect(actual.x + actual.w/2).toBeCloseTo(w/2, 0); expect(actual.y + actual.h/2).toBeCloseTo(h/2, 0)
      expect(actual.h).toBeCloseTo(box.h, 0); expect(actual.w).toBeCloseTo(box.w, 0)
      expect(await d.locator('.rich-text').innerHTML() === markup, '同一公告的清洗后正文必须一致').toBe(true)
      if (kind === 'long') { expect(actual.h).toBeCloseTo(h * .70, 0); await scrollAndTurn(page, i, items.length) }
      else { expect(actual.h).toBeLessThan(samples.get('long')!.box.h - 1); expect(actual.overflow).toBeLessThanOrEqual(1) }
      if (reduce) expect(await d.evaluate(el => [null, '::backdrop'].every(pseudo => {
        const s = getComputedStyle(el, pseudo)
        return s.animationName === 'none' && s.transitionDuration.split(',').every(t => parseFloat(t) === 0)
      }))).toBe(true)
      await d.getByRole('button', { name: '我知道了' }).click(); await expect(entry(page)).toBeFocused()
    }
  })
}

test('迟到配置和正文：取消、重开列表都不误标，手动仅标实际展示修订', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  const markCount = await observeMarks(page)
  const policy = await hold(page, bootstrap)
  const chunk = await hold(page, noticeChunk)
  try {
    const items = await notices(page, '/')
    expect(items.length, '需有未选择的公告才能验证未误标').toBeGreaterThan(1)
    await entry(page).press('Enter')
    const list = sheet(page)
    await expect(list).toHaveAttribute('data-presentation', 'center')
    const size = page.viewportSize()!, box = (await list.boundingBox())!
    expect(box.height).toBeLessThanOrEqual(size.height / 2 + 1)
    expect(box.y + box.height/2).toBeCloseTo(size.height/2, 0)
    await list.locator('[data-row]').first().click()
    await chunk.started
    await page.keyboard.press('Escape'); await expect(entry(page)).toBeFocused()
    await entry(page).press('Enter'); await expect(list).toBeVisible()
    const settled = Promise.all([page.waitForResponse(r => bootstrap(new URL(r.url()))),
      page.waitForResponse(r => noticeChunk(new URL(r.url())))])
    policy.release(); chunk.release(); await settled; await frame(page)
    await expect(list).toBeVisible(); expect(await seen(page)).toHaveLength(0); expect(markCount()).toBe(0)
    await list.locator('[data-row]').nth(1).click(); await article(detail(page), 1, items.length)
    await detail(page).getByRole('button', { name: '我知道了' }).click()
    await expect(entry(page)).toBeFocused(); expect(await seen(page)).toEqual([revision(items[1])])
    await entry(page).click(); await list.getByRole('link', { name: /公告收件箱/ }).click()
    await expect(page).toHaveURL(/\/inbox\?section=announcements$/); await expect(rows(page).first()).toBeVisible()
    expect(await seen(page)).toEqual([revision(items[1])])
    expect(markCount()).toBe(1)
  } finally { policy.release(); chunk.release() }
})

test('自动队列关闭一次才确认；刷新服从实际站点策略', async ({ page }) => {
  const markCount = await observeMarks(page)
  const [response, items] = await Promise.all([page.waitForResponse(r => bootstrap(new URL(r.url()))), notices(page, '/')])
  const popup = items.filter(r => Number(r.popupDisplay) === 1), d = detail(page)
  expect(popup.length, '站点需有开启自动弹出的公告').toBeGreaterThan(0)
  expect(response.ok()).toBe(true)
  const envelope = await response.json()
  expect(envelope.code).toBe(200)
  expect(envelope.data.site.notice_popup_every_visit).toMatch(/^(true|false)$/)
  const everyVisit = envelope.data.site.notice_popup_every_visit === 'true'
  await article(d, 0, popup.length); expect(await seen(page)).toHaveLength(0); expect(markCount()).toBe(0)
  if (popup.length > 1) await expect(d.getByRole('button', { name: '上一则公告' })).toBeDisabled()
  else await expect(d.getByRole('navigation')).toHaveCount(0)
  await page.keyboard.press('Escape'); await expect(entry(page)).toBeFocused()
  expect(await seen(page)).toEqual(popup.map(revision))
  await frame(page); expect(markCount()).toBe(1)
  await Promise.all([page.waitForResponse(r => bootstrap(new URL(r.url()))), notices(page, '/')])
  await expect(entry(page)).toBeVisible(); await frame(page)
  if (everyVisit) await article(d, 0, popup.length)
  else await expect(d).toHaveCount(0)
})

test('收件箱同帧关闭重开不吞新会话、焦点归新行，不标首页已读', async ({ page }) => {
  const items = await notices(page, inbox), d = detail(page)
  expect(items.length).toBeGreaterThan(1)
  await rows(page).first().press('Enter'); await article(d, 0, items.length)
  for (const i of [0,1]) {
    // Real close() queues a close event. Reopen before that task is delivered.
    await rows(page).nth(i).evaluate(el => {
      const trigger = el as HTMLButtonElement
      document.querySelector<HTMLButtonElement>('dialog:modal .notice-confirm')!.click()
      trigger.focus(); trigger.click()
    })
    await frame(page); await article(d, i, items.length); await expect(page.locator('dialog:modal')).toHaveCount(1)
  }
  await page.keyboard.press('Escape'); await expect(rows(page).nth(1)).toBeFocused()
  expect(await seen(page)).toHaveLength(0)
})

for (const theme of ['default','dark'] as const) test('阅读器颜色与无底关闭按钮 · ' + theme, async ({ page }) => {
  const [response] = await Promise.all([page.waitForResponse(r => new URL(r.url()).pathname === '/api/system/config/theme'),
    visit(page, '/account/services')])
  const policy = (await response.json()).data
  const root = page.locator('html')
  await expect(root).toHaveAttribute('data-theme', /.+/)
  if (await root.getAttribute('data-theme') !== theme) {
    const choice = page.getByRole('radio', { name: theme === 'dark' ? '深色' : '浅色' })
    test.skip(policy?.userSwitchEnabled !== 'true' || !policy.userThemeOptions?.split(',').includes(theme),
      '隔离站点未授权该主题；不改策略或伪造主题响应')
    await choice.click()
  }
  await notices(page, inbox); await expect(root).toHaveAttribute('data-theme', theme)
  await rows(page).first().click()
  const d = detail(page), dark = theme === 'dark', close = d.getByRole('button', { name: '关闭' })
  await expect(d).toHaveCSS('background-color', dark ? 'rgb(32, 32, 34)' : 'rgb(255, 255, 255)')
  await expect(close).toHaveCSS('background-color', 'rgba(0, 0, 0, 0)')
  await expect(close).toHaveCSS('color', dark ? 'rgb(176, 176, 181)' : 'rgb(109, 110, 115)')
  await expect(d.getByRole('button', { name: '我知道了' })).toHaveCSS('background-color', dark ? 'rgb(247, 247, 248)' : 'rgb(23, 23, 25)')
})
