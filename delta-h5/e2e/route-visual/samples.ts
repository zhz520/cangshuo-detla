import { readFileSync } from 'node:fs'
import ts from 'typescript'
import assert from 'node:assert/strict'

// Discover the literal array handed to createRouter; never silently skip new records/params.
const tree=ts.createSourceFile('routes.ts',readFileSync(new URL('../../src/app/routes.ts',import.meta.url),'utf8'),ts.ScriptTarget.Latest,true)
let array:ts.ArrayLiteralExpression|undefined, installed=false
function visit(n:ts.Node){
  if(ts.isVariableDeclaration(n)&&n.name.getText()==='routes'&&n.initializer&&ts.isArrayLiteralExpression(n.initializer))array=n.initializer
  if(ts.isCallExpression(n)&&n.expression.getText()==='createRouter'&&ts.isObjectLiteralExpression(n.arguments[0]!))
    installed ||= n.arguments[0].properties.some(p=>ts.isShorthandPropertyAssignment(p)&&p.name.text==='routes')
  n.forEachChild(visit)
}
visit(tree)
function literal(obj:ts.ObjectLiteralExpression,key:string){
  const prop=obj.properties.find(p=>p.name?.getText()===key)
  assert(prop&&ts.isPropertyAssignment(prop)&&ts.isStringLiteral(prop.initializer),'Unsupported route '+key)
  return prop.initializer.text
}
// Anonymous cold-entry checkpoint, inside the view (never a generic shell title).
const cases:Record<string,string> = {
  home:'暂无内容',
  catalog:'暂无内容',
  product:'矩阵双人服务',
  players:'本站暂未开放打手目录',
  player:'本站暂未开放打手目录',
  messages:'登录查看消息',
  conversation:'登录查看聊天',
  'conversation-by-order':'登录查看聊天',
  inbox:'登录查看通知',
  account:'登录账号',
  'account-home':'登录后查看个人主页',
  'public-user-home':'矩阵公开用户',
  login:'暂未启用登录方式',
  'bind-phone':'绑定已过期',
  'wechat-scan':'微信扫码登录确认',
  'wechat-notice':'登录后绑定',
  'account-security':'登录管理账号',
  profile:'登录后编辑资料',
  'account-privacy':'登录后管理隐私',
  library:'登录查看收藏与关注',
  services:'权益与资产',
  member:'登录后查看',
  coupons:'登录后查看',
  invites:'登录后查看',
  'lucky-wheel-records':'登录查看中奖记录',
  display:'暂无内容',
  identity:'登录后实名认证',
  wallet:'登录查看余额',
  'wallet-recharge':'登录后充值',
  terms:'暂无内容',
  privacy:'暂无内容',
  about:'暂无内容',
  maintenance:'服务暂时停止',
  orders:'登录查看我的订单',
  'guest-lookup':'查单码',
  'checkout-cart':'登录后合并结算',
  'checkout-repeat':'登录后再次下单',
  checkout:'登录后下单',
  order:'登录查看订单',
  'order-batch-payment':'登录后支付合单',
  'order-payment':'登录后支付',
  complaints:'登录查看投诉',
  'complaint-create':'登录查看投诉',
  'complaint-detail':'登录查看投诉',
  'review-create':'登录后继续',
  staff:'未配置有效',
  'work-tasks':'登录后查看待办',
  'player-home':'登录后进入',
  'player-apply':'登录后申请入驻',
  'player-homepage':'进入打手工作台',
  'player-inbox':'登录查看通知',
  'player-messages':'登录查看消息',
  'player-conversation':'登录查看聊天',
  'player-conversation-by-order':'登录查看聊天',
  'player-hall':'进入打手工作台',
  'player-orders':'进入打手工作台',
  'player-order':'进入打手工作台',
  'player-progress':'进入打手工作台',
  'team-candidates':'进入打手工作台',
  'player-invites':'进入打手工作台',
  'player-withdraw':'进入打手工作台',
  'player-withdraw-list':'进入打手工作台',
  'player-withdraw-detail':'进入打手工作台',
  'player-deposit-refund':'进入打手工作台',
  'player-earnings':'进入打手工作台',
  'player-earnings-detail':'进入打手工作台',
  'player-accounts':'进入打手工作台',
  'player-account-edit':'进入打手工作台',
  'player-reviews':'登录后继续',
  unavailable:'此页面暂不可用',
}
function registered(){
  assert(array&&installed)
  const rows=array.elements.map(obj=>{
    assert(ts.isObjectLiteralExpression(obj), 'Review new router record')
    const name=literal(obj,'name'), path=literal(obj,'path')
    const home=name==='home' && path==='/'
    assert(obj.properties.every(p=>ts.isPropertyAssignment(p) && (
      ['name','path','component','meta'].includes(p.name.getText()) ||
      (home && p.name.getText()==='beforeEnter' && ts.isIdentifier(p.initializer) && p.initializer.text==='enterHome')
    )), 'Review new router record: '+name)
    const url=path==='/:pathMatch(.*)*'?'/matrix/unknown/not-registered':path.replace(':id(\\d+)','17').replace(':batchNo','B202612060001')
    assert(!url.includes(':')&&cases[name], 'Add sample: '+name+' '+path)
    return {name,path,marker:cases[name]!,url:url+(['review-create','complaint-create'].includes(name)?'?orderId=17':'')}
  })
  assert.deepEqual(rows.map(r=>r.name).sort(),Object.keys(cases).sort())
  return rows
}
export const routes=registered()
