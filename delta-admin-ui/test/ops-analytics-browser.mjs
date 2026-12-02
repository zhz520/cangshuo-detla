// Compiled PC/staff-H5 routes with the network confined to the ephemeral fixture origin.
import assert from 'node:assert/strict'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { origin, serveDist, session, ok, assertResolvedComponents } from './admin-routes-browser-fixture.mjs'

const moduleId = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(moduleId) ? pathToFileURL(moduleId).href : moduleId)
const routes = ['/ops-analytics/customers', '/ops-analytics/coupons', '/ops-analytics/refunds', '/grab-risk']
const mock = {
  summary: { registeredUsers: 3, firstOrderUsers: 2, buyers: 2, repeatUsers: 1,
    claimed: 5, redeemed: 2, netDiscount: 12.5, turnover: 200 },
  trend: [{date: '2026-11-01',firstOrderUsers: 2}], distribution: [],
  ranking: [], records: [], total: 0, page: 1, pageSize: 20
}
const close = await serveDist(path.resolve('dist'))
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const mode of ['pc', 'staff-h5','cs']) {
    const h5 = mode === 'staff-h5', cs = mode === 'cs', reads = [], writes = []
    const {ctx,page,issues} = await session(browser, {h5, auth: cs ? 'cs' : 'admin', reduced: true,
      override: ({pathname,method,req}) => {
        if (!pathname.startsWith('/admin/ops-analytics/') && !pathname.startsWith('/admin/grab-risk/')) return
        if (method !== 'GET') { writes.push(method + ' ' + pathname); return ok(null) }
        reads.push(new URL(req.url()))
        if (pathname.startsWith('/admin/ops-analytics/')) return ok(mock)
        if (pathname.endsWith('/overview')) return ok({totalEvents:0,pendingEvents:0,openEvents:0,
          whitelistedEvents:0,activeWhitelist:0,byReason:[],byType:[]})
        return ok({records:[],total:0,page:1,size:20})
      }})
    try {
      for (const route of routes) {
        const prefix = h5 ? '/h5' : ''
        await page.goto(origin+prefix+route)
        if (cs) { await page.waitForURL('**/403'); continue }
        const topic = page.locator('main.ops-topic')
        await topic.locator('h1').waitFor()
        if (route.includes('ops-analytics')) {
          await topic.locator('.topic-results .topic-metrics dt').first().waitFor()
          assert.ok((await topic.innerText()).includes('北京'))
          assert.ok(reads.some(u=>u.pathname==='/api/admin'+route && u.searchParams.has('startDate') && u.searchParams.has('endDate')))
          await topic.getByRole('button',{name:'查询',exact:true}).click()
        } else {
          await topic.locator('.topic-metrics dt').first().waitFor()
          await topic.getByRole('button',{name:'限时白名单',exact:true}).click()
          await topic.getByRole('heading',{name:'限时白名单',exact:true}).waitFor()
          assert.ok(reads.some(u=>u.pathname==='/api/admin/grab-risk/whitelist'))
          assert.ok((await topic.innerText()).includes('白名单'))
        }
        assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth+1),false,'viewport overflow: '+route)
        await assertResolvedComponents(page)
      }
      assert.deepEqual([...issues],[])
      assert.deepEqual(writes,[])
      if(cs)assert.deepEqual(reads,[])
      console.log(mode+': 4/4 routes; '+(cs?'403 without report reads':'report/observation views verified')+'; zero feature writes')
    } finally { await ctx.close() }
  }
} finally { await browser?.close(); await close() }
