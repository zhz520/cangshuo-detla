// Built SPA; real controls and browser history. All API traffic stays inside
// the existing loopback fixture. No running app, production login or writes.
import assert from 'node:assert/strict'
import path from 'node:path'
import { appendFile } from 'node:fs/promises'
import { pathToFileURL } from 'node:url'
import { origin, serveDist, session, ok } from './admin-routes-browser-fixture.mjs'
import { dashboardRead } from './dashboard-entry-fixture.mjs'

const mod = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(mod) ? pathToFileURL(mod).href : mod)
const stop = await serveDist(path.resolve(process.argv[2] || 'dist'))
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const [reduced, theme] of [[false, 'dark'], [false, 'neumorphism'], [true, 'default']]) {
    let release
    const gate = new Promise(resolve => { release = resolve })
    const { page, ctx, issues } = await session(browser, { h5: true, reduced, theme, override: async input => {
      if (input.pathname === '/admin/order/list') { await gate; return ok({ records: [], total: 0 }) }
      return dashboardRead(input)
    } })
    try {
      await page.goto(origin + '/h5/profile', { waitUntil: 'networkidle' })
      const nav = page.getByRole('navigation', { name: 'H5 快捷导航' })
      const tab = text => nav.getByRole('button', { name: new RegExp('^' + text) })
      await page.evaluate(() => {
        window.marker = document.querySelector('.h5-tab-marker')
        window.samples = []
        const transform = el => new DOMMatrixReadOnly(getComputedStyle(el).transform)
        function sample() {
          const nodes = [...document.querySelectorAll('.h5-route-stack > .h5-page-frame')]
          const live = nodes.filter(el => !el.inert)
          const old = nodes.find(el => el.inert)
          const x = live[0] && transform(live[0]), y = old && transform(old)
          const marker = document.querySelector('.h5-tab-marker')
          const ink = document.querySelector('.h5-bottom-nav button.active svg .h5-icon-outline > *')
          window.samples.push({ path: location.pathname, count: nodes.length, live: live.length,
            hidden: !old || (old.getAttribute('aria-hidden') === 'true' && getComputedStyle(old).pointerEvents === 'none' && !old.contains(document.activeElement)),
            x: x?.m41, y: x?.m42, opacity: live[0] && +getComputedStyle(live[0]).opacity, oldOpacity: old && +getComputedStyle(old).opacity, exit: y?.m41, exitY: y?.m42, width: old?.offsetWidth, depth: live[0]?.dataset.depth,
            marker: marker && transform(marker).m41, stretch: marker && transform(marker.firstElementChild).a,
            trace: ink && parseFloat(getComputedStyle(ink).strokeDashoffset),
            inkOpacity: ink && +getComputedStyle(ink.parentNode).opacity,
            inkDuration: ink && getComputedStyle(ink).animationDuration, inkEase: ink && getComputedStyle(ink).animationTimingFunction })
          requestAnimationFrame(sample)
        }
        sample()
      })
      const readSamples = () => page.evaluate(() => window.samples)
      const reset = () => page.evaluate(() => { window.samples = [] })
      async function settled() {
        await page.waitForFunction(() => document.querySelectorAll('.h5-page-frame').length === 1 &&
          !document.querySelector('.h5-page-frame.viewport-enter-active,.h5-bottom-nav .is-playing') &&
          !document.querySelector('.h5-tab-marker')?.getAnimations({subtree:true}).length)
      }
      let step = 0
      async function move(action, target, sign) {
        await reset()
        await action()
        await page.waitForURL(origin + target)
        await settled()
        const rows = (await readSamples()).filter(f => f.path === target)
        if (process.env.STAFF_MOTION_TRACE) await appendFile(process.env.STAFF_MOTION_TRACE,
          JSON.stringify({ theme, reduced, step: ++step, target, sign, rows }) + '\n', 'utf8')
        assert.ok(rows.length && rows.every(f => f.live === 1 && f.count <= 2 && f.hidden))
        if (reduced) {
          assert.ok(rows.every(f => !f.exit && !f.x && !f.y && !f.trace && f.stretch === 1))
        } else {
          const pair = rows.filter(f => f.exit !== undefined)
          assert.ok(pair.some(f => f.x * sign > 1 && f.exit * sign < -1), 'both pages travel together: ' + target + ' ' + JSON.stringify(pair))
          assert.ok(pair.some(f => f.opacity > .10 && f.opacity < .90 && f.oldOpacity > .10 && f.oldOpacity < .90 &&
            Math.abs(f.exit) > 1 && Math.abs(f.x) > 1), 'one paint with both partial translations AND fades: ' + target)
          for (const [i, f] of pair.entries()) {
            assert.equal(f.y, 0); assert.equal(f.exitY, 0)
            const distance = f.depth === 'peer' ? 6 : 20
            assert.ok(Math.abs((f.x - f.exit) * sign - distance) < .6, 'both pages use the same bounded horizontal track')
            assert.ok(1 - Math.abs(f.x - f.exit) / f.width > .90 && Math.abs(f.opacity + f.oldOpacity - 1) < .08,
              'surfaces visibly overlap with complementary alpha')
            if (i) assert.ok(sign * (f.x - pair[i - 1].x) <= .5 && sign * (f.exit - pair[i - 1].exit) <= .5, 'monotonic X')
          }
        }
        console.log('PASS', theme, reduced ? 'reduce' : 'motion', target, 'samples=' + rows.length, 'paired=' + rows.filter(f => f.exit !== undefined).length)
        return rows
      }
      await settled()
      const peer = await move(() => tab('订单').click(), '/h5/order/list', -1)
      if (!reduced) {
        assert.ok(peer.some(f => f.stretch > 1.002), 'marker stretches without moving the hit target')
        assert.ok(peer.some(f => f.trace > .001 && f.trace < 1 && f.inkOpacity > .8 &&
          f.inkDuration === '0.54s' && f.inkEase === 'cubic-bezier(0.38, 0.05, 0.24, 1)'), 'visible 540ms outline redraw, storefront timing')
        console.log('PASS selected real path: 540ms storefront curve, then filled SVG')
      }
      assert.equal(await page.evaluate(() => window.marker === document.querySelector('.h5-tab-marker')), true)
      const active = nav.locator('[aria-current="page"]')
      assert.equal(await active.count(), 1)
      assert.ok(await active.evaluate(button => {
        const r = button.getBoundingClientRect(), m = document.querySelector('.h5-tab-marker i').getBoundingClientRect()
        return m.width <= r.width * .8 && m.height <= r.height * .8 && Math.abs((m.left + m.right - r.left - r.right) / 2) < 1
      }), 'settled marker is centered and smaller than the touch target')
      assert.ok(await active.locator('svg[aria-hidden=true] .h5-icon-solid [fill=currentColor]').evaluateAll(nodes =>
        nodes.length && nodes.every(n => getComputedStyle(n).fill === getComputedStyle(n).color && +getComputedStyle(n.parentNode).opacity === 1)))
      assert.equal(await active.locator('.h5-icon-outline').evaluate(el => +getComputedStyle(el).opacity), 0)
      const skeleton = page.locator('.h5-page-skeleton')
      await skeleton.waitFor()
      assert.equal(await skeleton.getAttribute('role'), 'status')
      assert.equal(await skeleton.innerText(), '正在加载订单')
      assert.equal(await skeleton.locator('.h5-sk-card').first().evaluate(el => getComputedStyle(el, '::after').animationName === 'none'), reduced)
      release()
      await skeleton.waitFor({ state: 'detached' })
      await move(() => tab('我的').click(), '/h5/profile', 1)
      const themeButton = page.getByRole('button', { name: /主题外观/ })
      await themeButton.evaluate(button => {
        window.entryInk = []
        button.addEventListener('animationstart', e => {
          const glyph = e.target.closest('svg')
          if (glyph) window.entryInk.push({ name: e.animationName, leading: glyph === button.querySelector('svg') })
        })
      })
      await themeButton.focus(); await page.keyboard.press('Enter')
      const dialog = page.getByRole('dialog', { name: '主题外观' })
      await dialog.waitFor()
      await page.waitForFunction(() => document.querySelector('.h5-bottom-sheet[data-detent]'))
      if (!reduced) await page.waitForFunction(() => window.entryInk.some(part => part.leading && part.name.startsWith('h5-')))
      else assert.deepEqual(await page.evaluate(() => window.entryInk), [])
      assert.ok(await page.evaluate(() => window.entryInk.every(part => part.leading)), 'decorative trailing glyph stays still')
      await dialog.getByRole('button').last().focus()
      await page.keyboard.press('Tab')
      assert.ok(await dialog.evaluate(el => el.contains(document.activeElement)))
      await page.keyboard.press('Escape')
      await dialog.waitFor({ state: 'hidden' })
      await page.waitForFunction(() => document.activeElement?.textContent.includes('主题外观') && !document.body.className.includes('popup-parent--hidden'))
      await move(() => tab('工作台').click(), '/h5/dashboard', -1)
      await move(() => page.getByRole('link', { name: '全部功能', exact: true }).click(), '/h5/modules', 1)
      await move(() => page.goBack(), '/h5/dashboard', -1)
      await move(() => tab('我的').click(), '/h5/profile', 1)
      await move(() => page.getByRole('link', { name: /系统通知/ }).click(), '/h5/notices', 1)
      await move(() => page.goBack(), '/h5/profile', -1)
      await move(() => page.goForward(), '/h5/notices', 1)
      await reset()
      await page.evaluate(() => history.back())
      await page.waitForURL('**/h5/profile')
      await page.evaluate(() => history.forward())
      await page.waitForURL('**/h5/notices')
      await settled()
      assert.ok((await readSamples()).every(f => f.live === 1 && f.count <= 2 && f.hidden))
      assert.equal(await page.locator('.h5-page-frame[inert],.viewport-departing,.h5-sheet-overlay:visible').count(), 0)
      assert.deepEqual([...issues], [])
      console.log('PASS rapid history, sheet focus/cleanup, skeleton, SVG and marker', reduced ? 'reduced' : 'normal')
    } finally { release(); await ctx.close() }
  }
} finally { await browser?.close(); await stop() }
