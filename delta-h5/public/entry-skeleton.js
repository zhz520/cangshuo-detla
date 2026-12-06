;(() => {
  // Shared by raw HTML, the age-policy wait and Vue's local feedback. No controls or text
  // are fabricated. Only structure is inferred; this code never opens a route or fetches.
  // Presentation only. Canonical paths share a family when their real layouts agree.
  // The router remains the sole authority for navigation, parameters and access.
  const families={
    home:['/','/pages/index/index'], catalog:['/catalog','/pages/category/index','/pages/product/list'],
    players:['/players','/pages/players/index'], player:['/players/:id','/users/:id','/pages/players/detail'],
    product:['/products/:id','/pages/product/detail'], account:['/account','/account/home','/pages/mine/index'],
    messages:['/messages','/inbox','/work/player/messages','/work/player/inbox','/pages/chat/list','/pages-player/chat/list','/pages/message/index'],
    chat:['/messages/:id','/messages/by-order/:id','/work/player/messages/:id','/work/player/messages/by-order/:id','/pages/chat/room','/pages-player/chat/room'],
    records:['/orders','/account/lucky-wheel-records','/complaints','/work/player/orders','/work/player/hall','/work/tasks','/work/player/invites','/pages/order/list','/pages-player/order/list','/pages-player/hall/index','/pages/workbench/index','/pages/complaint/list','/pages-player/invite/list'],
    order:['/orders/:id','/work/player/orders/:id','/pages/order/detail','/pages-player/order/detail'],
    checkout:['/checkout/:id','/checkout/cart','/checkout/repeat/:id','/pages/order/create'],
    payment:['/orders/:id/pay','/orders/batch/:batchNo/pay','/pages/order/pay','/wallet/recharge','/pages/wallet/recharge'],
    money:['/wallet','/work/player/earnings','/work/player/earnings/detail','/work/player/withdraw/history','/pages/wallet/index','/pages-player/earnings/index','/pages-player/earnings/detail','/pages-player/withdraw/list'],
    document:['/legal/terms','/legal/privacy','/legal/about','/complaints/:id','/work/player/withdraw/history/:id','/pages/agreement/user','/pages/agreement/privacy','/pages/agreement/about','/pages/complaint/detail','/pages-player/withdraw/detail'],
    form:['/login','/login/bind-phone','/login/wechat-scan','/orders/lookup','/account/profile','/account/identity','/reviews/new','/complaints/new','/work/player/homepage','/work/player/apply','/work/player/orders/:id/progress','/work/player/accounts/edit','/work/player/withdraw','/work/player/deposit/refund','/pages/login/index','/pages/login/bind-phone','/pages/order/lookup','/pages/mine/profile','/pages/mine/identity','/pages/review/create','/pages/complaint/create','/pages-player/profile/introduction','/pages-player/apply/index','/pages-player/order/progress','/pages-player/account/edit','/pages-player/withdraw/index','/pages-player/deposit/refund'],
    settings:['/account/security','/account/privacy','/account/services','/account/wechat-notifications','/work/player/accounts','/pages/mine/security','/pages/mine/privacy-center','/pages/mine/services','/pages/wechat/binding','/pages-player/account/list'],
    dashboard:['/work/player','/pages-player/mine/index'],
    benefits:['/account/membership','/account/invites','/pages/membership/index','/pages/invites/index'],
    coupons:['/account/coupons','/pages/coupons/index'],
    directory:['/account/library','/display','/work/player/orders/:id/invite','/work/player/reviews','/pages/mine/library','/pages/display/index','/pages-player/invite/teammate','/pages-player/review/list'],
    status:['/maintenance','/work/staff','/pages/maintenance/index','/pages-cs/login/index'],
  }
  const layouts=new Map(Object.entries(families).flatMap(([kind,paths])=>paths.map(path=>[path,kind])))
  function layoutFor(path){
    const clean=path.replace(/^\/?#\//,'/').split(/[?#]/,1)[0].replace(/\/+$/,'') || '/'
    return layouts.get(clean.replace(/\/\d+(?=\/|$)/g,'/:id').replace(/^\/orders\/batch\/[^/]+\/pay$/,'/orders/batch/:batchNo/pay')) || 'unavailable'
  }
  const el=(type,cls,...kids)=>{
    const n=document.createElement(type); n.className='sk-'+cls;n.append(...kids);return n
  }
  const mark=cls=>el('i',cls)
  const lines=()=>el('div','lines',mark('line'),mark('line short'))
  const row=(shape='thumb')=>el('div','row',mark(shape),lines(),mark('action'))
  const rows=(shape,n=3)=>el('div','rows',...Array.from({length:n},()=>row(shape)))
  const chips=()=>el('div','chips',mark('chip'),mark('chip'),mark('chip'))
  const tiles=()=>el('div','tiles',...Array.from({length:4},()=>el('div','tile',mark('pic'),lines())))
  const facts=()=>el('div','facts',...Array.from({length:3},lines))
  const profile=()=>el('div','profile',mark('avatar'),lines())
  const shortcuts=()=>el('div','shortcuts',...Array.from({length:4},()=>el('div','shortcut',mark('icon'),mark('line'))))
  const features={
    home:()=>[el('div','banner',el('div','brand',mark('icon'),lines())),mark('search'),shortcuts(),mark('notice'),chips(),tiles()],
    catalog:()=>[el('div','columns',el('div','rail',...Array.from({length:5},()=>mark('line'))),
      el('div','stack',chips(),mark('filter'),rows('thumb')))],
    players:()=>[chips(),mark('filter'),rows('avatar',4)],
    product:()=>[mark('cover'),lines(),mark('price'),facts(),mark('purchase')],
    player:()=>[mark('backdrop'),profile(),chips(),facts(),lines(),el('div','album',mark('pic'),mark('pic'),mark('pic')),mark('purchase')],
    account:()=>[profile(),mark('balance'),shortcuts(),rows('icon')],
    messages:()=>[rows('icon',2),rows('avatar')], chat:()=>[mark('bubble'),mark('reply'),mark('bubble')],
    money:()=>[mark('balance'),facts(),rows('icon',2)], document:()=>[lines(),facts(),lines()],
    form:()=>[lines(),mark('search'),lines(),mark('search'),mark('action')],
    dashboard:()=>[profile(),facts(),shortcuts(),rows('icon')],
    settings:()=>[rows('icon',2),rows('icon',4)], coupons:()=>[chips(),rows('price')],
    records:()=>[chips(),rows('thumb')],
    order:()=>[mark('notice'),row('thumb'),facts(),lines(),mark('purchase')],
    checkout:()=>[row('thumb'),rows('icon',2),mark('search'),facts(),mark('purchase')],
    payment:()=>[mark('price'),rows('icon',2),mark('purchase')],
    benefits:()=>[mark('balance'),facts(),rows('icon')], directory:()=>[chips(),rows('avatar')],
    status:()=>[mark('icon'),lines(),mark('action')], unavailable:()=>[lines(),mark('action')],
  }
  class DeltaSkeleton extends HTMLElement {
    // State-table clients can query a path without mounting or navigating to the page.
    static layoutFor(path){return layoutFor(path)}
    static get observedAttributes(){return ['scope','path']}
    connectedCallback(){
      this.draw()
      const boot=this.closest('#boot-pending')
      if(boot){
        const remaining=160-performance.now()
        if(remaining>0){
          boot.style.opacity='0'
          this.timer=setTimeout(()=>{boot.style.opacity=''},remaining)
        }
      }
    }
    disconnectedCallback(){clearTimeout(this.timer)}
    attributeChangedCallback(){if(this.isConnected)this.draw()}
    draw(){
      const raw=this.getAttribute('path') || (location.pathname==='/' && location.hash.startsWith('#/') ? location.hash.slice(1) : location.pathname)
      const kind=layoutFor(raw), scope=this.getAttribute('scope') || 'region'
      this.dataset.layout=kind
      let nodes
      if(scope==='region'){
        if(kind==='home') nodes=this.closest('.home-categories')?[shortcuts()]:[tiles()]
        else if(kind==='catalog') nodes=this.closest('.search-section')?[chips()]:[rows('thumb')]
        else if(kind==='messages'||kind==='players') nodes=[rows('avatar',2)]
        else if(kind==='records') nodes=[rows('thumb',2)]
        else if(kind==='directory') nodes=[rows('avatar',2)]
        else if(kind==='chat') nodes=[mark('bubble')]
        else nodes=[lines()]
      }else{
        nodes=features[kind]()
        if(scope==='entry')nodes.unshift(el('div','toolbar',mark('title'),mark('icon')))
      }
      this.replaceChildren(...nodes)
    }
  }
  customElements.define('delta-skeleton',DeltaSkeleton)
})()
