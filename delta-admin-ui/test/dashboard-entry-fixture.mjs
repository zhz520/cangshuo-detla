// Non-empty, distinguishable reads for cold-entry and interaction checks.
// Only the existing loopback fixture calls this; no staff credentials or live data.
import { ok } from './admin-routes-browser-fixture.mjs'

const trend = Array.from({ length: 30 }, (_, i) => ({
  date: '2026-06-' + String(i + 1).padStart(2, '0'), uniqueVisitors: 15 + i,
  activeUsers: 7 + i, orders: i + 1, effectiveOrders: i, revenue: 30 + i
}))
export function dashboardRead({ pathname, method, req }) {
  if (method !== 'GET') return
  switch (pathname) {
    case '/admin/home/dashboard': return ok({ todayOrders: 31, yesterdayOrders: 27, todayAmount: 120 })
    case '/cs/dashboard': return ok({ todayOrders: 4, pendingAssign: 1, pendingOrders: [
      { orderNo: 'QA-PENDING-01', productName: '演练商品完整名称', amount: 32, createdAt: '2026-06-01 09:00' }
    ] })
    case '/cs/analytics': return ok({ today: { uniqueVisitors: 47, effectiveOrders: 9, revenue: 83 },
      presence: { onlinePlayers: 42, offlinePlayers: 12, frozenPlayers: 2, onDutyCs: 3 },
      trend7Days: trend.slice(-7), trend30Days: trend,
      funnel: [{ stage: 'visit', label: '演练访问', value: 47, rateFromVisits: 100 }] })
    case '/admin/statistics/user': return ok({ newUserTrend: [{ dt: '2026-06-30', cnt: 9 }], paidUserRate: 50 })
    case '/admin/statistics/player': return ok({ ratingDistribution: [{ rating_level: 5, cnt: 3 }],
      incomeRank: [{ nickname: '排行样本', total_income: 106 }] })
    case '/cs/analytics/players': {
      const q = new URL(req.url()).searchParams, scope = q.get('scope'), page = Number(q.get('page'))
      const size = Number(q.get('pageSize')), keyword = q.get('keyword') || ''
      const rows = Array.from({ length: 42 }, (_, i) => ({ id: i + 1, nickname: scope + '-伙伴-' + (i + 1),
        levelName: '演练等级', activeOrderCount: 2, lastOnlineAt: '2026-06-30' }))
        .filter(row => row.nickname.includes(keyword))
      return ok({ total: rows.length, rows: rows.slice((page - 1) * size, page * size) })
    }
  }
}

// Demo is a staff permission, not a third authenticated role or a different login URL.
export function entryOptions(h5, auth, theme) {
  if (auth !== 'demo') return { h5, auth, theme, override: dashboardRead }
  return { h5, auth: 'admin', theme, override: input => {
    if (input.method === 'GET' && input.pathname === '/cs/permissions') return ok(['demo.read'])
    if (input.method === 'GET' && input.pathname === '/admin/demo/overview') return ok({
      total: 9, masked: true, productCount: 1, products: [{ name: '演示商品样本' }],
      orderSummary: [{ status: 'PAID', total: 3 }]
    })
  } }
}

// Do not stop at the router shell: wait for actual records in each allowed panel.
export async function entryReady(page, { h5, auth, theme }) {
  await page.waitForFunction(id => (document.documentElement.dataset.theme || 'default') === id, theme)
  if (auth === 'anonymous') return page.getByPlaceholder('用户名').waitFor()
  if (auth === 'demo') {
    const visible = page.locator('.demo-page')
    await visible.getByText('演示账号仅可查看').waitFor()
    await visible.getByText('演示商品样本').waitFor()
    await visible.getByText('待接单', { exact: true }).waitFor()
    return visible.getByLabel('已脱敏').waitFor()
  }
  await page.locator('.dashboard[aria-busy="false"]').waitFor()
  if (h5) {
    await page.locator('.presence-line button').filter({ hasText: '在线打手' }).getByText('42').waitFor()
    await page.locator('.today-grid').getByText('47', { exact: true }).waitFor()
  } else if (auth === 'cs') {
    await page.getByText('QA-PENDING-01', { exact: true }).waitFor()
  } else {
    await page.locator('.analytics-panel').getByText('2026-06-24', { exact: true }).waitFor()
    await page.getByText('排行样本', { exact: true }).waitFor()
    await page.getByText('演练访问', { exact: true }).waitFor()
  }
}
