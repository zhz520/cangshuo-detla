import { pageData } from './topic-model.js'

const field = (key, label, kind = 'count') => ({ key, label, kind })
const name = (key, label) => field(key, label, 'text')
const money = (k, n) => field(k, n, 'money')
const rate = (k, n) => field(k, n, 'percent')
const first = field('firstOrderUsers', '首单人数')
const claimed = field('claimed', '本期领取券数'), cohort = field('cohortRedeemed', '领取同期群已用券数'), redeemed = field('redeemed', '本期实际用券订单'), redemption = rate('redemptionRate', '领取同期群转化率')
const discount = money('netDiscount', '净让利'), turnover = money('turnover', '净成交额')
const orderStates = { PAID: '已支付', ASSIGNED: '已指派', WAITING_TEAMMATE: '等待队友', ACCEPTED: '已接单', IN_PROGRESS: '服务中',
  COMPLETED: '已完成', CONFIRMED: '已确认', REVIEWED: '已评价', DISPUTED: '争议中', ARBITRATED: '已仲裁', REFUNDING: '退款中', REFUNDED: '已退款' }
export const topics = {
  customers: {
    title: '新客首单与复购', basis: '首单转化率 = 区间注册且截至期末已首单的人数 / 区间注册人数；复购率 = 区间买家中截至期末累计有效订单至少两笔的人数 / 区间买家数。排除游客和全额退款订单。',
    metrics: [field('registeredUsers', '注册人数'), first, rate('conversionRate', '首单转化率'), field('avgHours', '平均首单耗时（小时）'), field('medianHours', '首单耗时中位数（小时）'), field('buyers', '区间买家'), field('repeatUsers', '复购买家'), rate('repeatRate', '复购率')],
    charts: [{ source: 'trend', title: '首单人数趋势', labelKey: 'date', metrics: [first] },
      { source: 'distribution', title: '区间购买频次分布（笔）', labelKey: 'bucket', metrics: [field('users', '买家数')] }],
    titleRows: '新客首单明细',
    columns: [name('maskedNickname', '客户'), field('registeredAt', '注册时间', 'time'), field('firstOrderAt', '首单时间', 'time'), name('firstProduct', '首单商品'), money('firstAmount', '首单净额'), field('effectiveOrders', '累计有效单数')]
  },
  refunds: {
    title: '退款原因与商品退款率', basis: '申请按提交日，成功退款按完成日，支付单按支付日。退款率 = 区间成功退款笔数 / 区间支付单数，跨期退款可使比率超过 100%；分母为零显示 —。',
    metrics: [field('requests', '退款申请'), field('refunded', '成功退款笔数'), money('refundAmount', '退款金额'), field('paidOrders', '支付单数'), rate('refundRate', '退款率')],
    charts: [{ source: 'distribution', title: '退款原因分布', labelKey: 'reason', metrics: [field('requests', '申请笔数'), rate('share', '申请占比'), money('refundAmount', '退款金额')] }],
    breakdown: { source: 'ranking', title: '商品退款排行（最多 100 个）', columns: [name('productName', '商品'), name('productId', '商品 ID'), field('refunded', '退款笔数'), field('paidOrders', '支付单数'), rate('refundRate', '退款率'), money('refundAmount', '退款金额')] },
    titleRows: '退款客户明细',
    columns: [name('maskedNickname', '客户'), field('refunded', '退款笔数'), money('refundAmount', '退款金额'), field('paidOrders', '支付单数'), rate('refundRate', '退款率')]
  },
  coupons: {
    title: '优惠券核销与净让利', basis: '领取同期群转化率 = 本期领取且截至期末已使用的券数 / 本期领取券数。本期实际用券订单按支付日计，可含往期领券。净成交额扣本期退款；净让利按本期券抵扣减本期全额退款冲回，可为负，不含会员折扣。',
    metrics: [claimed, cohort, redemption, redeemed, field('buyers', '核销买家'), field('recovered', '退券笔数'), discount, turnover],
    charts: [{ source: 'ranking', title: '模板净让利排行（前 10）', labelKey: 'templateLabel', metrics: [discount], limit: 10 }],
    breakdown: { source: 'ranking', title: '券模板排行（最多 100 个）', columns: [name('templateName', '模板'), name('templateId', '模板 ID'), claimed, cohort, redemption, redeemed, discount, turnover] },
    titleRows: '本期用券支付与退款明细',
    columns: [name('orderNo', '订单号'), name('maskedNickname', '客户'), name('couponName', '优惠券'), money('originalAmount', '订单原价'), money('discountAmount', '原券抵扣'), money('netDiscount', '本期净让利'),
      { key: 'paidInPeriod', label: '本期支付', format: v => v === true ? '是' : v === false ? '否' : '—' },
      { key: 'refundedInPeriod', label: '本期退款', format: v => v === true ? '是' : v === false ? '否' : '—' }, { key: 'orderStatus', label: '订单状态', format: v => orderStates[v] || v }, { key: 'recovered', label: '是否退券', format: v => v == null ? '无法判定' : v ? '已退券' : '未退券' }]
  }
}

export function toReport(topic, data) {
  const config = topics[topic]
  if (!data?.summary || typeof data.summary !== 'object') throw new Error('分析汇总数据不完整')
  const rowsFor = key => {
    if (!Array.isArray(data[key])) throw new Error('分析分组数据不完整')
    return data[key]
  }
  return {
    summary: data.summary,
    charts: config.charts.map(chart => {
      const source = rowsFor(chart.source)
      let rows = chart.limit ? source.slice(0, chart.limit) : source
      if (chart.labelKey === 'templateLabel') rows = rows.map(row => ({ ...row, templateLabel: `${row.templateName || '未命名'} #${row.templateId}` }))
      return { ...chart, rows }
    }),
    breakdown: config.breakdown && { ...config.breakdown, rows: rowsFor(config.breakdown.source) },
    ...pageData(data.records, data.total)
  }
}
