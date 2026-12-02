import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

const read = path => readFile(new URL('../' + path, import.meta.url), 'utf8')

test('H5 uses the dedicated mobile dashboard while PC compact keeps the desktop dashboard', async () => {
  const dashboard = await read('src/views/dashboard/index.vue')
  const mobile = await read('src/views/dashboard/MobileDashboard.vue')

  assert.match(dashboard, /<MobileDashboard v-if="h5Shell"/)
  assert.match(dashboard, /<DesktopDashboard v-else/)
  assert.match(await read('src/views/dashboard/DesktopDashboard.vue'), /class="dashboard-desktop"/)
  assert.match(mobile, /roleLabel.*props\.isAdmin \? '管理员' : '客服'/)
  assert.match(mobile, /上班打卡/)
  for (const label of ['今日待办', '待指派', '退款审批', '投诉处理', '提现审核', '在线打手', '离线打手', '冻结打手', '当班客服']) {
    assert.match(mobile, new RegExp(label))
  }
  for (const label of ['今日数据', '常用功能', '人员状态']) {
    assert.match(mobile, new RegExp(label))
  }
  assert.match(mobile, /v-for="entry in shortcuts"/)
  assert.match(mobile, /class="status-grid"/)
  assert.match(mobile, /class="today-grid"/)
  assert.match(mobile, /class="icon-grid"|class="icon-grid product-grid"/)
})

test('mobile dashboard prioritizes order data and uses live analytics and player drilldown APIs', async () => {
  const mobile = await read('src/views/dashboard/MobileDashboard.vue')
  assert.match(mobile, /getDashboardAnalytics/)
  assert.match(mobile, /getDashboardPlayers/)
  for (const label of ['访客数', '登录日活', '有效订单', '已收款']) {
    assert.match(mobile, new RegExp(label))
  }
  assert.match(mobile, /openPlayers\('ONLINE'\)/)
  assert.match(mobile, /openPlayers\('OFFLINE'\)/)
  assert.match(mobile, /openPlayers\('FROZEN'\)/)
  assert.match(mobile, /openTasks\(item\.kind\)/)
  assert.match(mobile, /buildMobileNavigationSections\(groups,/)
  assert.match(mobile, /grid-template-columns:repeat\(4,minmax\(0,1fr\)\)/)
  assert.match(mobile, /to="\/h5\/modules"/)
  assert.match(mobile, /getShiftStatus/)
  assert.match(mobile, /changeShift/)
})

test('PC compact uses a navigation drawer and H5 owns the bottom navigation', async () => {
  const layout = await read('src/layout/index.vue')
  const h5 = await read('src/layout/H5Layout.vue')
  assert.match(layout, /class="mobile-page-title"/)
  assert.match(layout, /compact-menu-btn/)
  assert.match(layout, /class="compact-navigation-drawer"/)
  assert.match(layout, /<SidebarNavigation/)
  assert.doesNotMatch(layout, /class="mobile-bottom-nav"/)
  assert.match(layout, /flex-wrap: nowrap/)
  assert.match(layout, /calc\(20px\s*\+\s*var\(--app-safe-bottom\)\)/)
  assert.match(layout, /<button v-if="!isCompact" class="collapse-btn"/)
  assert.doesNotMatch(layout, /class="mobile-navigation"/)
  assert.match(h5, /<H5TabBar :items="tabs"/)
  const tabs = await read('src/components/h5/H5TabBar.vue')
  assert.match(tabs, /class="h5-bottom-nav"/)
  for (const label of ['工作台', '订单', '待办', '消息', '我的']) {
    assert.match(h5, new RegExp(label))
  }
  assert.match(tabs, /flex:\s*1 1 0/)
})

test('list pages inherit the automatic mobile table-to-card adapter', async () => {
  const layout = await read('src/layout/index.vue')
  const responsive = await read('src/styles/responsive.css')
  const adapter = await read('src/utils/mobile-table-cards.js')
  assert.match(layout, /installMobileTableCards\(main\.value\?\.\$el\)/)
  assert.match(adapter, /dataset\.mobileLabel/)
  assert.match(adapter, /MutationObserver/)
  assert.match(responsive, /\.el-table\.mobile-card-table/)
  assert.match(responsive, /grid-template-columns:repeat\(2,minmax\(0,1fr\)\)/)
})

test('mobile dashboard builds all operation shortcuts from the same role and permission navigation', async () => {
  const mobile = await read('src/views/dashboard/MobileDashboard.vue')
  for (const route of ['/product/list', '/product/category']) {
    assert.match(mobile, new RegExp(route.replaceAll('/', '\\/')))
  }
  assert.match(mobile, /preferred\.filter\(\(\[path\]\) => byPath\.has\(path\)\)/)
  assert.match(mobile, /buildNavigation\(router\.options\.routes, role, can, platformFeatureAllowed\)/)
  assert.match(mobile, /const role = props\.isAdmin \? 'admin' : 'cs'/)
})
