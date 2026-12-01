// Policy is reviewed by humans; route counts, SFC edges and legacy entry points are derived.
export const modules = {
  catalog: {
    label: '商城与打手目录', risk: 'P1 · 租户展示 / 购买入口',
    verify: '分类筛选、搜索、分页和返回位置；下架或停购不出现直购；规格售罄不可下单。主图、轮播和头像取真实媒体、不灰化，预览能退出。',
    specs: ['audit-catalog', 'storefront-controls', 'storefront-entries', 'sku', 'proof-motion'],
  },
  account: {
    label: '认证、个人资料与权益', risk: 'P0 · 身份与隐私',
    verify: '微信/手机号登录与绑定分开；核验前不提交，失败可重试；收藏与关注切换不串列表，注销须二次确认；实名材料不可公开。权益展示以服务端为准。',
    specs: ['account-home', 'audit-accounts', 'migration', 'regulated', 'remaining', 'legacy-layout'],
  },
  chat: {
    label: '消息、会话与公告', risk: 'P1 · 角色与未读状态',
    verify: '客户/打手进入同一视图时各用自己的身份；检查私聊无权限、分页失败、按需标记已读；公开公告可展开，通知目标随角色变化。',
    specs: ['audit-accounts', 'migration', 'parity', 'remaining'],
  },
  order: {
    label: '下单、订单与售后', risk: 'P0 · 资金 / 幂等',
    verify: '游客查单与绑定区分；报价变动重新确认，不确定的写入不自动重试；查看支付、指派、评价、投诉、退款的允许/拒绝状态与长内容。',
    specs: ['audit-orders', 'remaining', 'migration', 'regulated', 'sku', 'parity'],
  },
  wallet: {
    label: '客户余额与充值', risk: 'P0 · 支付',
    verify: '余额和流水取客户读接口；选套餐前支付不可用，价格变化重选。二维码与流水到账不是同一状态；模拟数据不构成真实支付验收。',
    specs: ['audit-orders', 'migration', 'remaining'],
  },
  workforce: {
    label: '打手工作台、待办与工作人员入口', risk: 'P0 · 身份 / 资金',
    verify: '接单验证码、队友资格、打手会话、提现凭证和账户脱敏；Tab 与客户导航隔离。工作人员只按配置跳独立后台，不带当前凭据，无配置不得跳。',
    specs: ['audit-workforce', 'workforce', 'legacy-layout', 'regulated', 'proof-motion', 'parity'],
  },
  shared: {
    label: '维护、兜底与公共壳', risk: 'P1 · 可达性 / 错误恢复',
    verify: '首次年龄配置失败不加载业务；维护重试依据状态；未知路径有退路。返回、焦点、弹层关闭、动态减少、主题与公开媒体分别验收。',
    specs: ['audit-shell', 'legacy-routes', 'remaining', 'legacy-layout', 'proof-motion'],
  },
}
