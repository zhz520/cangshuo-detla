const simple: Record<string, string> = {
  '/pages/index/index': '/',
  '/pages/category/index': '/catalog',
  '/pages/product/list': '/catalog',
  '/pages/players/index': '/players',
  '/pages/mine/index': '/account',
  '/pages/mine/security': '/account/security',
  '/pages/mine/profile': '/account/profile',
  '/pages/mine/privacy-center': '/account/privacy',
  '/pages/mine/library': '/account/library',
  '/pages/mine/services': '/account/services',
  '/pages/membership/index': '/account/membership',
  '/pages/coupons/index': '/account/coupons',
  '/pages/invites/index': '/account/invites',
  '/pages/display/index': '/display',
  '/pages/mine/identity': '/account/identity',
  '/pages/wallet/index': '/wallet',
  '/pages/wallet/recharge': '/wallet/recharge',
  '/pages/login/index': '/login',
  '/pages/login/bind-phone': '/login/bind-phone',
  '/pages/wechat/binding': '/account/wechat-notifications',
  '/pages/agreement/user': '/legal/terms',
  '/pages/agreement/privacy': '/legal/privacy',
  '/pages/agreement/about': '/legal/about',
  '/pages/maintenance/index': '/maintenance',
  '/pages/order/list': '/orders',
  '/pages/order/lookup': '/orders/lookup',
  '/pages/complaint/list': '/complaints',
  '/pages/complaint/create': '/complaints/new',
  '/pages/review/create': '/reviews/new',
  '/pages/chat/list': '/messages',
  '/pages/message/index': '/inbox',
  '/pages/workbench/index': '/work/tasks',
  '/pages-cs/login/index': '/work/staff',
  '/pages-player/mine/index': '/work/player',
  '/pages-player/apply/index': '/work/player/apply',
  '/pages-player/profile/introduction': '/work/player/homepage',
  '/pages-player/chat/list': '/work/player/messages',
  '/pages-player/hall/index': '/work/player/hall',
  '/pages-player/order/list': '/work/player/orders',
  '/pages-player/invite/list': '/work/player/invites',
  '/pages-player/withdraw/index': '/work/player/withdraw',
  '/pages-player/withdraw/list': '/work/player/withdraw/history',
  '/pages-player/deposit/refund': '/work/player/deposit/refund',
  '/pages-player/account/list': '/work/player/accounts',
  '/pages-player/account/edit': '/work/player/accounts/edit',
  '/pages-player/earnings/index': '/work/player/earnings',
  '/pages-player/earnings/detail': '/work/player/earnings/detail',
  '/pages-player/review/list': '/work/player/reviews',
}
const details: Record<string, string> = {
  '/pages/product/detail': '/products',
  '/pages/players/detail': '/players',
  '/pages/player/detail': '/players',
  '/pages/order/detail': '/orders',
  '/pages/complaint/detail': '/complaints',
  '/pages-player/order/detail': '/work/player/orders',
  '/pages-player/withdraw/detail': '/work/player/withdraw/history',
}

// Same origin and a closed list of routes. OAuth callbacks can carry a search
// before the legacy hash and query values after it; neither should be dropped.
export function legacyDestination(path: string, search: string, hash: string): string | undefined {
  if (path !== '/' || !/^#\/pages(?:\/|-)/.test(hash)) return
  const fragment = hash.slice(1)
  const index = fragment.indexOf('?')
  const old = index === -1 ? fragment : fragment.slice(0, index)
  const query = new URLSearchParams(search)
  new URLSearchParams(index === -1 ? '' : fragment.slice(index + 1)).forEach((value, key) => {
    if (!query.has(key)) query.set(key, value)
  })
  let target = Object.hasOwn(simple, old) ? simple[old] : undefined
  if (Object.hasOwn(details, old)) {
    const id = query.get('id') ?? ''
    if (/^[1-9][0-9]{0,18}$/.test(id)) { target = details[old] + '/' + id; query.delete('id') }
  }
  if(old==='/pages/product/list'||old==='/pages/category/index'||old==='/pages/product/detail') {
    for(const [from,to] of [['categoryId','category'],['parentCategoryId','parent'],['playerId','player'],['designatedPlayerId','player']]){
      const value=query.get(from)
      if(!query.has(to)&&value&&/^[1-9]\d{0,18}$/.test(value))query.set(to,value)
      query.delete(from)
    }
    const keyword=query.get('keyword')
    if(keyword){query.set('q',keyword.trim().slice(0,50));query.delete('keyword')}
  }
  if (old === '/pages/order/pay') {
    const id = query.get('orderId') ?? query.get('id') ?? ''
    if (/^[1-9][0-9]{0,18}$/.test(id)) target = '/orders/' + id + '/pay'
    for (const key of ['id','orderId','amount']) query.delete(key)
  }
  if (old === '/pages-player/order/progress' || old === '/pages-player/invite/teammate') {
    const id = query.get('orderId') ?? query.get('id') ?? ''
    if (/^[1-9]\d{0,18}$/.test(id)) {
      target='/work/player/orders/'+id+(old.endsWith('/teammate')?'/invite':'/progress')
      const replace=query.get('replacedTeammateId')
      if (replace) query.set('replace',replace)
    }
    for (const key of ['orderId','id','replacedTeammateId']) query.delete(key)
  }
  if (old === '/pages/order/create') {
    const id = query.get('productId') ?? ''
    const repeat=query.get('repeatOrderId') ?? ''
    if (/^[1-9][0-9]{0,18}$/.test(repeat)) target='/checkout/repeat/'+repeat
    else if (/^[1-9][0-9]{0,18}$/.test(id)) {
      target='/checkout/'+id
      const player=query.get('designatedPlayerId') ?? query.get('playerId') ?? ''
      if (/^[1-9][0-9]{0,18}$/.test(player)) query.set('player',player)
      const spec=query.get('specCombination') ?? query.get('specInfo')
      if(spec) query.set('spec',spec.slice(0,2000))
    }
    for (const key of ['productId','repeatOrderId','playerId','designatedPlayerId','amount','specCombination','specInfo']) query.delete(key)
  }
  if (old === '/pages/chat/room' || old === '/pages-player/chat/room') {
    const id = query.get('sessionId') ?? ''
    const orderId=query.get('orderId') ?? ''
    const base=old.includes('pages-player')?'/work/player/messages/':'/messages/'
    if (/^[1-9][0-9]{0,18}$/.test(id)) target=base+id
    else if (/^[1-9][0-9]{0,18}$/.test(orderId)) target=base+'by-order/'+orderId
    for (const key of ['sessionId','orderId', 'name', 'chatRole']) query.delete(key)
  }
  if (!target) return '/unavailable'
  const suffix = query.toString()
  return suffix ? target + '?' + suffix : target
}

// 登录或绑定完成后只回到站内允许的业务页，并从回跳地址移除授权凭据参数。
export function safeReturn(raw: unknown): string {
  if (typeof raw !== 'string' || !raw.startsWith('/') || raw.startsWith('//') || /[\\\x00-\x1f]/.test(raw)) return '/'
  const url = new URL(raw, 'https://local.invalid')
  if (url.origin !== 'https://local.invalid') return '/'
  const dest = legacyDestination(url.pathname, url.search, url.hash) ?? (url.pathname + url.search)
  const testPath = dest.split('?')[0]
  if (!/^\/(?:catalog|inbox|display|users\/[1-9][0-9]{0,18}|players(?:\/[1-9][0-9]{0,18})?|(?:products|checkout(?:\/repeat)?)\/[1-9][0-9]{0,18}|orders(?:\/[1-9][0-9]{0,18}(?:\/pay)?)?|reviews\/new|complaints(?:\/(?:new|[1-9][0-9]{0,18}))?|messages(?:\/(?:by-order\/)?[1-9][0-9]{0,18})?|wallet(?:\/recharge)?|account(?:\/(?:wechat-notifications|security|identity|home|profile|privacy|library|services|membership|coupons|invites|lucky-wheel-records))?|work\/(?:player(?:\/apply)?|tasks))?$/.test(testPath)) return '/'
  const sanitized = new URL(dest, 'https://local.invalid')
  for (const key of ['ticket', 'wechat_ticket', 'code', 'state', 'token']) sanitized.searchParams.delete(key)
  return sanitized.pathname + sanitized.search
}
