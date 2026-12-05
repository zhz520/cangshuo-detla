import test from 'node:test'
import assert from 'node:assert/strict'
import {buildMobileNavigationSections} from '../src/utils/mobile-navigation.js'
import {buildInventory} from '../../deploy/qa/theme-route-inventory.mjs'
import {buildNavigation, activeNavigationMenu} from '../src/utils/navigation.js'

const screen = (path, title, roles = ['admin', 'cs'], extra = {}) => ({path,children:[{path:'',meta:{title,roles,...extra}}]})
const paths = groups => groups.flatMap(group => group.items.flatMap(item => item.children || [item])).map(item => item.path)

test('child permissions and parent roles both restrict navigation without leaving empty groups', () => {
  const routes=[screen('/dashboard','仪表盘'),screen('/order/list','订单列表'),screen('/complaint','投诉处理'),
    screen('/privacy-requests','隐私申请',['admin'],{permission:'user.manage'}),
    {path:'/system',meta:{roles:['admin']},children:[{path:'roles',meta:{title:'角色与权限',roles:['admin','cs']}}]}]
  const visible=buildNavigation(routes,'cs',permission=>permission==='order.read')
  assert.deepEqual(paths(visible),['/dashboard','/order/list'])
  assert(visible.every(group=>group.items.length&&group.items.every(item=>!item.children||item.children.length)))
})

test('grouping retains every visible screen once, excludes hidden pages, and never changes route records', () => {
  const routes=[screen('/dashboard','仪表盘'),screen('/player','打手管理'),screen('/invitations','入驻邀请',['admin','cs'],{permission:'player.manage'}),
    screen('/material-review','主页素材审核',['admin','cs'],{permission:'media.review'}),screen('/future','未来功能'),
    screen('/product/create','新增商品',['admin'],{hidden:true})]
  const before=JSON.stringify(routes),groups=buildNavigation(routes,'admin',()=>true),visible=paths(groups)
  assert.deepEqual(new Set(visible),new Set(['/dashboard','/player','/invitations','/material-review','/future']))
  assert.equal(visible.length,new Set(visible).size)
  assert.equal(groups.find(group=>group.id==='other').items[0].path,'/future')
  assert.equal(JSON.stringify(routes),before)
  assert.equal(activeNavigationMenu('/material-review',groups),'nav-players')
})

test('a limited administrator cannot see finance, chat or configuration entries without their grants', () => {
  const routes=[screen('/order/list','订单列表'),screen('/settlements','自动分账台账'),screen('/rewards','打赏记录'),
    screen('/platform/income-analysis','收益对比分析'),screen('/chat/record','聊天记录'),screen('/system/config','系统配置')]
  assert.deepEqual(paths(buildNavigation(routes,'admin',permission=>permission==='order.read')),['/order/list'])
})

test('paid feature routes are hidden until the platform reports them enabled',()=>{
  const routes=[screen('/dashboard','仪表盘'),screen('/wechat/accounts','公众号与通知',['admin'],{permission:'system.manage',feature:'official_wechat_notifications'}),screen('/system/email-notifications','邮件通知',['admin'],{permission:'system.manage',feature:'email_notifications'}),screen('/system/player-layout','打手目录默认布局',['admin'],{permission:'system.manage',feature:'player_directory_layouts'})]
  assert.deepEqual(paths(buildNavigation(routes,'admin',()=>true,()=>false)),['/dashboard'])
  assert.deepEqual(paths(buildNavigation(routes,'admin',()=>true,()=>true)),['/dashboard','/wechat/accounts','/system/player-layout','/system/email-notifications'])
})

test('公众号与通知入口随付费权益显示且保留账号管理子页',()=>{
  const routes=[screen('/dashboard','仪表盘'),{
    path:'/wechat',meta:{title:'公众号与通知',roles:['admin']},children:[{
      path:'accounts',meta:{title:'公众号与通知',roles:['admin'],permission:'system.manage',feature:'official_wechat_notifications'}
    }]
  }]
  assert.deepEqual(paths(buildNavigation(routes,'admin',()=>true,()=>false)),['/dashboard'])
  assert.deepEqual(paths(buildNavigation(routes,'admin',()=>true,()=>true)),['/dashboard','/wechat/accounts'])
})

test('PC and staff H5 register the protected review screen and show it under user management', async () => {
  const path = '/user/identity-review'
  const { routes } = await buildInventory()
  for (const prefix of ['', '/h5']) {
    const entry = routes.admin.find(r => r.path === prefix + path)
    assert.equal(entry?.component, '@/views/user/IdentityReview.vue')
    assert.deepEqual(entry.meta.roles, ['admin'])
    assert.equal(entry.meta.permission, 'user.manage')
    assert.equal(entry.meta.feature, 'identity_verification')
  }
  const meta = routes.admin.find(r => r.path === path).meta
  const entries = [screen(path, meta.title, meta.roles, meta)]
  for (const [role, grant, enabled, expected] of [
    ['admin', 'user.manage', true, true], ['cs', 'user.manage', true, false],
    ['admin', 'user.read', true, false], ['admin', 'user.manage', false, false]
  ]) {
    const groups = buildNavigation(entries, role, p => p === grant, () => enabled)
    assert.deepEqual(paths(groups), expected ? [path] : [])
    assert.equal(activeNavigationMenu(path, groups), expected ? 'nav-users' : null)
    const mobile = buildMobileNavigationSections(groups, [], { [path]: 2 })
    assert.deepEqual(mobile.flatMap(g => g.items.map(i => [i.route, i.badge])), expected ? [[path, 2]] : [])
  }
})

test('settings editors have one administrator entry while customer service retains invitations', () => {
  const routes = [
    screen('/system/config','系统配置',['admin']), screen('/invitations','入驻邀请',['admin','cs'],{permission:'player.manage'}),
    screen('/marketing/membership','会员等级',['admin'],{permission:'system.manage'}),
    screen('/system/email-notifications','邮件通知',['admin'],{permission:'system.manage'})
  ]
  assert.deepEqual(paths(buildNavigation(routes,'admin',()=>true)), ['/marketing/membership', '/system/config'])
  assert.equal(activeNavigationMenu('/marketing/membership', buildNavigation(routes,'admin',()=>true)), 'nav-marketing')
  assert.deepEqual(paths(buildNavigation(routes,'cs',p=>p==='player.manage')), ['/invitations'])
  assert.deepEqual(paths(buildNavigation(routes,'admin',p=>p==='player.manage')), ['/invitations'])
})

test('paid reports and platform configuration respect both staff grants and feature authorization', () => {
  const routes = [screen('/platform/features', '功能商城', ['admin']), screen('/platform/updates', '系统更新', ['admin']),
    screen('/platform/income-analysis', '收益对比分析', ['admin'], { permission: 'finance.read', feature: 'advanced_income_reports' })]
  assert.deepEqual(paths(buildNavigation(routes, 'admin', () => false, () => true)), [])
  assert.deepEqual(paths(buildNavigation(routes, 'admin', code => code === 'finance.read', () => false)), [])
  assert.deepEqual(paths(buildNavigation(routes, 'admin', code => code === 'finance.read', () => true)), ['/platform/income-analysis'])
  assert.deepEqual(paths(buildNavigation(routes, 'cs', () => true, () => true)), [])
})
