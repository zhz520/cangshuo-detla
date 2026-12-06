// Ownership crosswalk, not a claim that an endpoint or a transaction was tested.
import assert from 'node:assert/strict'
import { parse } from '@babel/parser'
import { buildInventory } from '../../deploy/qa/theme-route-inventory.mjs'
const areas=[
  ['店铺与目录','home catalog product','/system/banner /system/notice /product/list /product/category /product/recommend-category /product/create /product/edit/:id /marketing/flash-sales /system/config','SysConfigController ProductController ProductSkuController ProductAddonController'],
  ['打手目录与展示','players player player-homepage','/player /player-level /system/player-layout /system/config','PlayerController SysConfigController'],
  ['会话与通知','messages conversation conversation-by-order inbox player-inbox player-messages player-conversation player-conversation-by-order','/chat/service /chat/quick-reply /chat/routing /chat/record /chat/record/:id /system/notice /system/sensitive-words /wechat/accounts','ChatController OfficialWechatController'],
  ['账号与身份','account account-home public-user-home login wechat-scan bind-phone wechat-notice account-security profile account-privacy identity services','/user/list /user/identity-review /privacy-requests /system/sms-account /system/identity-account /system/config /wechat/accounts','UserLoginPolicyController UserController PublicUserHomeController OfficialWechatController WechatQrLoginController'],
  ['收藏、会员与邀请','library member coupons invites','/user/list /marketing/membership /marketing/coupons /marketing/invites /invitations','UserController CouponController'],
  ['转盘抽奖与记录','lucky-wheel-records','/marketing/lucky-wheel','LuckyWheelController LuckyWheelAdminController'],
  ['租户展示与条款','display terms privacy about maintenance unavailable','/platform/themes /system/config /system/content /platform/updates','ContentConfigController ThemePublicController'],
  ['钱包及充值','wallet wallet-recharge','/system/recharge-packages /system/config /user/list','WalletController SysConfigController'],
  ['下单、履约与支付','orders guest-lookup checkout-cart checkout-repeat checkout order order-payment order-batch-payment','/order/list /product/form-fields /product/edit/:id /player-level /marketing/coupons /system/config /relay /replace /fulfillment-review','OrderController OrderBatchController ProductSkuController ProductAddonController SysConfigController'],
  ['售后与评价','complaints complaint-create complaint-detail review-create player-reviews','/complaint /refund /order/list /order/reviews /fulfillment-review','ComplaintController OrderController ReviewController'],
  ['工作人员入口与任务','staff work-tasks','/system/config /system/roles /system/admin /staff-shifts /dashboard','SysConfigController'],
  ['打手工作台与协同','player-home player-apply player-hall player-orders player-order player-progress team-candidates player-invites','/player /player-level /material-review /order/list /fulfillment-review /relay /replace /staff-shifts /system/reward-grab','PlayerWorkController PlayerController OrderController'],
  ['打手资金','player-withdraw player-withdraw-list player-withdraw-detail player-deposit-refund player-earnings player-earnings-detail player-accounts player-account-edit','/withdraw /player/deposits /deposit-refunds /settlements /rewards /system/config','PlayerDepositRefundController WithdrawController'],
]
const operational='/login /wechat-binding /403 /:pathMatch(.*)* /user/spending-rank /statistics/income-daily /platform/features /platform/income-analysis /wechat/tools /wechat/content /system/email-notifications /system/operation-log /grab-risk /ops-analytics/coupons /ops-analytics/customers /ops-analytics/refunds /system/media'.split(' ')
const staffMobileOnly=new Set(['/h5/tasks','/h5/messages','/h5/notices','/h5/profile','/h5/modules'])
export async function crossSurface({routes,legacy,legacyKey,rootFiles,read,probes}){
  const backend=(await buildInventory(parse)).routes.admin,pc=backend.filter(r=>r.variant==='pc'),pcPaths=new Set(pc.map(r=>r.path))
  const map=new Map(),listed=new Set(operational)
  const groups=areas.map(([label,names,admin,server])=>{
    const controls=admin.split(' '),servers=server.split(' ').map(c=>{
      const matches=rootFiles.filter(f=>f.endsWith('/'+c+'.java')&&f.includes('/src/main/'))
      assert.equal(matches.length,1,'Check server owner '+c);return matches[0]
    })
    for(const a of controls){assert(pcPaths.has(a),'Unknown admin route '+a);listed.add(a)}
    for(const n of names.split(' ')){assert(!map.has(n),'Duplicate client '+n);map.set(n,label)}
    return {label,controls,servers}
  })
  assert.deepEqual([...map.keys()].sort(),routes.map(r=>r.name).sort(),'Unclassified customer route')
  assert.deepEqual([...listed].sort(),[...pcPaths].sort(),'Classify new management routes explicitly')
  const h5Only=backend.filter(r=>r.variant==='h5'&&!pcPaths.has(r.path.replace(/^\/h5(?=\/)/,''))).map(r=>r.path)
  assert.deepEqual(h5Only.sort(),[...staffMobileOnly].sort(),'Classify standalone staff mobile routes explicitly')
  const publicFile=rootFiles.find(f=>f.endsWith('/SysConfigController.java')&&f.includes('/src/main/'))
  const method=read(publicFile).split('getSiteConfig() {')[1]?.split('return R.ok(map);')[0];assert(method,'Review public site projection')
  const fields=[...new Set([...method.matchAll(/map\.put\("([^"]+)"/g)].map(x=>x[1]).concat([...method.matchAll(/List\.of\(([^)]*)\)/g)].flatMap(x=>[...x[1].matchAll(/"([^"]+)"/g)].map(y=>y[1]))))]
  const consumers=rootFiles.filter(f=>f.startsWith('delta-h5/src/')&&/\.(ts|vue)$/.test(f)).map(f=>[f,read(f)])
  return {kind:'静态双向责任清单，非功能验收。关联的是应共同核查的业务入口，不是一一对应的请求记录。',groups,
    customer:routes.map(r=>({...r,area:map.get(r.name),legacy:legacy.filter(x=>x.target===legacyKey(r)).map(x=>x.legacy),hasSubpageVisualProbe:probes.has(r.name)})),
    management:backend.map(({path,title,component,variant})=>{const key=variant==='h5'?path.replace(/^\/h5(?=\/)/,''):path
      const match=groups.filter(g=>g.controls.includes(key)).map(g=>g.label);assert(match.length||operational.includes(key)||(variant==='h5'&&staffMobileOnly.has(path)),'Review admin-only route '+path)
      return {path,title,component,variant,areas:match,purpose:match.length?'业务配置或运营入口':'后台独立功能，不要求 H5 复制后台页面'}}),
    siteProjection:{file:publicFile,fields:fields.map(key=>({key,h5LiteralReferences:consumers.filter(([,s])=>s.includes(key)).map(([f])=>f)})),limit:'文本命中不是保存或读回验证；无引用不自动定性为漏功能。押金、抽佣优先使用角色业务接口，非公开默认值。'}}
}
