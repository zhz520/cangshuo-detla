import { observeScrollArea } from './observeScrollArea'
import { homeOutlet, enterHome } from './homeOutlet'
import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'

export const links = [
  { to: '/', activeIcon: 'tab-home-active', label: '首页', icon: 'tab-home' },
  { to: '/catalog', activeIcon: 'tab-catalog-active', label: '分类', icon: 'tab-catalog' },
  { to: '/players', activeIcon: 'tab-players-active', label: '打手', icon: 'tab-players' },
  { to: '/messages', activeIcon: 'tab-messages-active', label: '消息', icon: 'tab-messages' },
  { to: '/account', activeIcon: 'tab-account-active', label: '我的', icon: 'tab-account' },
] as const

// Match the four stable entry points from the previous player shell.
export const playerLinks = [
  { to:'/work/player/hall', label:'大厅', icon:links[0].icon, activeIcon:links[0].activeIcon },
  { to:'/work/player/orders', label:'订单', activeIcon:'tab-orders-active', icon:'tab-orders' },
  { to:'/work/player/messages', label:'消息', icon:links[3].icon, activeIcon:links[3].activeIcon },
  { to:'/work/player', label:'我的', icon:links[4].icon, activeIcon:links[4].activeIcon },
] as const

const routes: RouteRecordRaw[] = [
  { path: '/', name: 'home', component: homeOutlet, beforeEnter: enterHome, meta: { tab: 0, title: '电竞服务' } },
  { path: '/catalog', name: 'catalog', component: () => import('../features/catalog/CatalogView.vue'), meta: { tab: 1, title: '分类' } },
  { path: '/products/:id(\\d+)', name: 'product', component: () => import('../features/catalog/ProductView.vue'), meta: { title: '服务详情' } },
  { path: '/players', name: 'players', component: () => import('../features/catalog/PlayersView.vue'), meta: { tab: 2, title: '打手列表' } },
  { path: '/players/:id(\\d+)', name: 'player', component: () => import('../features/catalog/PlayerView.vue'), meta: { title: '打手详情' } },
  { path: '/messages', name: 'messages', component: () => import('../features/chat/ConversationListView.vue'), meta: { tab: 3, title: '消息' } },
  { path: '/messages/:id(\\d+)', name: 'conversation', component: () => import('../features/chat/ConversationView.vue'), meta: { title: '聊天记录' } },
  { path: '/messages/by-order/:id(\\d+)', name: 'conversation-by-order', component: () => import('../features/chat/ConversationView.vue'), meta: { title: '订单会话' } },
  { path: '/inbox', name: 'inbox', component: () => import('../features/chat/InboxView.vue'), meta: { title: '通知与公告' } },
  { path: '/account', name: 'account', component: () => import('../features/account/AccountView.vue'), meta: { tab: 4, title: '我的' } },
  { path: '/login', name: 'login', component: () => import('../features/account/LoginView.vue'), meta: { title: '登录' } },
  { path: '/login/bind-phone', name: 'bind-phone', component: () => import('../features/account/PhoneBindingView.vue'), meta: { title: '绑定手机号' } },
  { path: '/login/wechat-scan', name: 'wechat-scan', component: () => import('../features/account/WechatScanConfirmView.vue'), meta: { title: '微信扫码确认登录' } },
  { path: '/account/wechat-notifications', name: 'wechat-notice', component: () => import('../features/account/WechatNoticeView.vue'), meta: { title: '公众号消息通知' } },
  { path: '/account/security', name: 'account-security', component: () => import('../features/account/SecurityView.vue'), meta: { title: '账号与安全' } },
  { path: '/account/home', name: 'account-home', component: () => import('../features/account/UserHomeView.vue'), meta:{title:'个人主页'} },
  { path: '/users/:id(\\d+)', name: 'public-user-home', component: () => import('../features/account/UserHomeView.vue'), meta: { title: '用户主页' } },
  { path: '/account/profile', name: 'profile', component: () => import('../features/account/ProfileView.vue'), meta:{title:'编辑资料'} },
  { path: '/account/privacy', name: 'account-privacy', component: () => import('../features/account/PrivacyView.vue'), meta:{title:'隐私与注销'} },
  { path: '/account/library', name: 'library', component: () => import('../features/account/LibraryView.vue'), meta:{title:'收藏与关注'} },
  { path: '/account/services', name: 'services', component: () => import('../features/account/ServicesView.vue'), meta:{title:'设置'} },
  { path: '/account/membership', name: 'member', component: () => import('../features/account/BenefitsView.vue'), meta:{title:'会员等级'} },
  { path: '/account/coupons', name: 'coupons', component: () => import('../features/account/BenefitsView.vue'), meta:{title:'优惠券'} },
  { path: '/account/invites', name: 'invites', component: () => import('../features/account/BenefitsView.vue'), meta:{title:'邀请好友'} },
  { path: '/display', name: 'display', component: () => import('../features/account/DisplayView.vue'), meta:{title:'消费展示'} },
  { path: '/account/identity', name: 'identity', component: () => import('../features/account/IdentityView.vue'), meta: { title: '实名认证' } },
  { path: '/wallet', name: 'wallet', component: () => import('../features/wallet/WalletView.vue'), meta: { title: '余额与流水' } },
  { path: '/wallet/recharge', name: 'wallet-recharge', component: () => import('../features/wallet/RechargeView.vue'), meta: { title: '余额充值' } },
  { path: '/legal/terms', name: 'terms', component: () => import('../features/account/LegalView.vue'), meta: { title: '服务协议' } },
  { path: '/legal/privacy', name: 'privacy', component: () => import('../features/account/LegalView.vue'), meta: { title: '隐私政策' } },
  { path: '/legal/about', name: 'about', component: () => import('../features/account/LegalView.vue'), meta: { title: '关于我们' } },
  { path: '/maintenance', name: 'maintenance', component: () => import('../shared/MaintenanceView.vue'), meta:{title:'服务维护'} },
  { path: '/orders', name: 'orders', component: () => import('../features/order/OrderListView.vue'), meta: { title: '我的订单' } },
  { path: '/account/lucky-wheel-records', name: 'lucky-wheel-records', component: () => import('../features/order/LuckyWheelRecordsView.vue'), meta: { title: '我的中奖记录' } },
  { path: '/orders/lookup', name: 'guest-lookup', component: () => import('../features/order/GuestLookupView.vue'), meta:{title:'游客订单查询'} },
  { path: '/checkout/cart', name: 'checkout-cart', component: () => import('../features/order/CartCheckoutView.vue'), meta: { title: '合并结算' } },
  { path: '/checkout/repeat/:id(\\d+)', name: 'checkout-repeat', component: () => import('../features/order/CheckoutView.vue'), meta:{title:'再次下单'} },
  { path: '/checkout/:id(\\d+)', name: 'checkout', component: () => import('../features/order/CheckoutView.vue'), meta: { title: '确认下单' } },
  { path: '/orders/batch/:batchNo/pay', name: 'order-batch-payment', component: () => import('../features/order/BatchPaymentView.vue'), meta: { title: '合并订单支付' } },
  { path: '/orders/:id(\\d+)', name: 'order', component: () => import('../features/order/OrderView.vue'), meta: { title: '订单详情' } },
  { path: '/orders/:id(\\d+)/pay', name: 'order-payment', component: () => import('../features/order/PaymentView.vue'), meta: { title: '订单支付' } },
  { path: '/complaints', name: 'complaints', component: () => import('../features/order/ComplaintView.vue'), meta:{title:'投诉记录'} },
  { path: '/complaints/new', name: 'complaint-create', component: () => import('../features/order/ComplaintView.vue'), meta:{title:'提交投诉'} },
  { path: '/complaints/:id(\\d+)', name: 'complaint-detail', component: () => import('../features/order/ComplaintView.vue'), meta:{title:'投诉详情'} },
  { path: '/reviews/new', name: 'review-create', component: () => import('../features/order/ReviewView.vue'), meta:{title:'评价服务'} },
  { path: '/work/staff', name: 'staff', component: () => import('../features/workforce/StaffEntryView.vue'), meta:{title:'工作人员入口'} },
  { path: '/work/tasks', name: 'work-tasks', component: () => import('../features/workforce/TasksView.vue'), meta:{title:'待办事项'} },
  { path: '/work/player', name: 'player-home', component: () => import('../features/workforce/PlayerHomeView.vue'), meta:{title:'打手工作台',playerTab:3} },
  { path: '/work/player/apply', name: 'player-apply', component: () => import('../features/workforce/EnrollmentView.vue'), meta:{title:'申请打手入驻'} },
  { path: '/work/player/homepage', name: 'player-homepage', component: () => import('../features/workforce/PlayerHomepageView.vue'), meta:{title:'我的打手主页'} },
  { path: '/work/player/inbox', name: 'player-inbox', component: () => import('../features/chat/InboxView.vue'), meta:{title:'打手通知'} },
  { path: '/work/player/messages', name: 'player-messages', component: () => import('../features/chat/ConversationListView.vue'), meta:{title:'打手消息',playerTab:2} },
  { path: '/work/player/messages/:id(\\d+)', name: 'player-conversation', component: () => import('../features/chat/ConversationView.vue'), meta:{title:'打手聊天'} },
  { path: '/work/player/messages/by-order/:id(\\d+)', name: 'player-conversation-by-order', component: () => import('../features/chat/ConversationView.vue'), meta:{title:'订单会话'} },
  { path: '/work/player/hall', name: 'player-hall', component: () => import('../features/workforce/PlayerOrderListView.vue'), meta:{title:'接单大厅',playerTab:0} },
  { path: '/work/player/orders', name: 'player-orders', component: () => import('../features/workforce/PlayerOrderListView.vue'), meta:{title:'我的接单',playerTab:1} },
  { path: '/work/player/orders/:id(\\d+)', name: 'player-order', component: () => import('../features/workforce/PlayerOrderView.vue'), meta:{title:'接单详情'} },
  { path: '/work/player/orders/:id(\\d+)/progress', name: 'player-progress', component: () => import('../features/workforce/PlayerOrderView.vue'), meta:{title:'服务进度'} },
  { path: '/work/player/orders/:id(\\d+)/invite', name: 'team-candidates', component: () => import('../features/workforce/TeamCandidatesView.vue'), meta:{title:'选择队友'} },
  { path: '/work/player/invites', name: 'player-invites', component: () => import('../features/workforce/InvitesView.vue'), meta:{title:'协同邀请'} },
  { path: '/work/player/withdraw', name: 'player-withdraw', component: () => import('../features/workforce/WithdrawView.vue'), meta:{title:'打手提现'} },
  { path: '/work/player/withdraw/history', name: 'player-withdraw-list', component: () => import('../features/workforce/FinanceRecordsView.vue'), meta:{title:'提现记录'} },
  { path: '/work/player/withdraw/history/:id(\\d+)', name: 'player-withdraw-detail', component: () => import('../features/workforce/FinanceRecordsView.vue'), meta:{title:'提现详情'} },
  { path: '/work/player/deposit/refund', name: 'player-deposit-refund', component: () => import('../features/workforce/DepositRefundView.vue'), meta:{title:'押金退款'} },
  { path: '/work/player/earnings', name: 'player-earnings', component: () => import('../features/workforce/FinanceRecordsView.vue'), meta:{title:'打手收益'} },
  { path: '/work/player/earnings/detail', name: 'player-earnings-detail', component: () => import('../features/workforce/FinanceRecordsView.vue'), meta:{title:'收益明细'} },
  { path: '/work/player/accounts', name: 'player-accounts', component: () => import('../features/workforce/PayoutAccountsView.vue'), meta:{title:'收款账户'} },
  { path: '/work/player/accounts/edit', name: 'player-account-edit', component: () => import('../features/workforce/PayoutAccountsView.vue'), meta:{title:'编辑收款账户'} },
  { path: '/work/player/reviews', name: 'player-reviews', component: () => import('../features/order/ReviewView.vue'), meta:{title:'收到的评价'} },
  { path: '/:pathMatch(.*)*', name: 'unavailable', component: () => import('../shared/UnavailableView.vue'), meta: { title: '页面暂不可用' } },
]

// Construct history only after boot has mapped an incoming legacy URL.
export function createAppRouter(history=createWebHistory()) {
  let cancelScroll:(()=>void)|undefined
  const router=createRouter({
    history, routes,
    scrollBehavior(to,from,saved){
      cancelScroll?.()
      if(!saved)return to.path!==from.path?{top:0}:false
      // History owns the exact entry, including its filters. Returning a coordinate
      // while the list is still a short skeleton would permanently clamp it to zero.
      const stack=document.getElementById('content')
      const fits=()=>document.documentElement.scrollHeight-innerHeight>=saved.top &&
        (to.name!=='players'||!!stack?.querySelector('.roster:not([data-layout-pending])'))
      if(!stack || !saved.top || !['home','catalog','players','library'].includes(String(to.name)) || fits())return saved
      const position=saved
      return new Promise<typeof position|false>(resolve=>{
        const inputs=['wheel','touchstart','pointerdown','keydown']
        function finish(restore:boolean){
          observer.disconnect();clearTimeout(timer)
          for(const type of inputs)window.removeEventListener(type,cancel,true)
          if(cancelScroll===cancel)cancelScroll=undefined
          resolve(restore && router.currentRoute.value===to?position:false)
        }
        const cancel=()=>finish(false)
        const observer=observeScrollArea(stack,()=>{if(fits())finish(true)})
        const timer=window.setTimeout(()=>finish(true),1500)
        cancelScroll=cancel
        for(const type of inputs)window.addEventListener(type,cancel,{passive:true,capture:true})
      })
    },
  })
  router.beforeEach(()=>{cancelScroll?.()})
  return router
}
