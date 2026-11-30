// Private to player-routing-browser.mjs. Only the loopback fixture sees these synthetic records.
import { ok } from './admin-routes-browser-fixture.mjs'

export const routing = '/admin/cs-routing'
export const levels = [{ id: 2, name: '专精', status: 1 }, { id: 4, name: '停用等级', status: 0 }]
const staff = [{ id: 7, nickname: '值班甲', online: 1 }, { id: 8, nickname: '值班乙', online: 0 }]
const tree = [{ id: 52, name: '大分类', children: [{ id: 53, name: '小分类' }] }]
const paged = records => ok({ records, total: records.length })

export function playerRoutingFixture() {
  const players = ['甲', '乙'].map((suffix, i) => ({
    id: 37 + i, nickname: '申请' + suffix, realName: '资料' + suffix, phone: '138****00' + (37 + i),
    status: 'PENDING', gameLevel: '排位' + suffix, serviceTypes: '教学' + suffix,
    level: 1, skillTags: ['复盘'], introduction: '申请简介' + suffix, depositStatus: 'PAID',
    depositPaidAmount: 20, depositRequiredAmount: 20
  }))
  const groups = [{ id: 3, name: '晚班组', enabled: 1, leaderId: 7, memberIds: '7,8', memberCount: 2, remark: '组备注' }]
  const rules = [{ id: 41, matchType: 'PRODUCT', targetId: 83, targetName: '未在首页的商品',
    assigneeType: 'GROUP', assigneeId: 3, assigneeName: '晚班组', enabled: 1, remark: '原备注' }]
  const calls = []
  let rejectNext = false
  async function override({ pathname: p, method, req }) {
    if (!(/^\/(admin|cs)\/(player(?:-level)?|order|review)\//.test(p) ||
        p.startsWith(routing + '/') || ['/product/list', '/product/category/tree'].includes(p))) return
    const query = Object.fromEntries(new URL(req.url()).searchParams)
    const body = req.postData() ? req.postDataJSON() : null
    calls.push({ method, p, query, body })
    if (method === 'GET') {
      if (/\/(admin|cs)\/player\/list$/.test(p)) return paged(players.filter(row =>
        (!query.keyword || row.nickname.includes(query.keyword)) && (!query.status || row.status === query.status)
        && (!query.taskId || row.id === Number(query.taskId))))
      if (p === '/admin/player-level/list') return ok(levels)
      if (/\/player\/37$/.test(p)) return ok(players[0])
      if (/\/player\/37\/transactions$/.test(p)) return paged([{ id: 9, type: 'INCOME', amount: 6, remark: '入账备注' }])
      if (p === '/admin/player/37/deposits') return ok([{ id: 11, paymentNo: 'QA-DEPOSIT', amount: 20, status: 'PAID' }])
      if (p === '/admin/player/37/grab-metrics') return ok({ counters: {}, recentOrders: [] })
      if (p.endsWith('/order/list')) return paged([{ id: 19, orderNo: 'QA-ORDER', status: 'ASSIGNED' }])
      if (p === '/admin/review/list') return paged([{ id: 23, rating: 4, content: '服务评价' }])
      if (p === routing + '/staff') return ok(staff)
      if (p === routing + '/rules') return ok(rules)
      if (p === routing + '/groups') return ok(groups)
      if (p === routing + '/ratings') return ok({ summary: { average: 4, total: 1 }, recent: [{ csName: '值班甲', rating: 4, comment: '最近评价内容' }] })
      if (p === '/product/category/tree') return ok(tree)
      if (p === '/product/list') return paged(query.keyword === '远程' ? [{ id: 86, name: '远程商品' }] : [])
    } else {
      if (rejectNext) {
        rejectNext = false
        return { status: 200, body: { code: 409, msg: '夹具暂拒写入' } }
      }
      const review = p.match(/^\/(admin|cs)\/player\/(37|38)\/(approve|reject|audit)$/)
      if (method === 'PUT' && review) {
        const row = players.find(r => r.id === Number(review[2]))
        row.status = review[3] === 'audit' ? body.status : review[3] === 'approve' ? 'ACTIVE' : 'REJECTED'
        row.nickname = '回读' + row.id
        return ok(null)
      }
      if (method === 'POST' && p === routing + '/groups') {
        const existing = groups.find(g => g.id === body.id)
        if (!existing) throw Error('unexpected group write')
        Object.assign(existing, body, { name: '回读:' + body.name, memberIds: body.memberIds.join(','), memberCount: body.memberIds.length })
        return ok(null)
      }
      if (method === 'POST' && (p === routing + '/rules' || p === routing + '/rules/batch')) {
        for (const targetId of body.targetIds || [body.targetId]) {
          const existing = rules.find(row => row.id === body.id)
          const row = { ...body, id: existing?.id ?? 100 + rules.length, targetId,
            targetName: ({ 83: '未在首页的商品', 86: '远程商品', 52: '大分类', 53: '小分类' })[targetId],
            assigneeName: body.assigneeType === 'GROUP' ? '晚班组' : '值班甲', remark: '回读:' + body.remark }
          if (existing) Object.assign(existing, row)
          else rules.push(row)
        }
        return ok(null)
      }
    }
    throw Error('unhandled player/routing fixture: ' + method + ' ' + p)
  }
  return { override, calls, rejectNext: () => { rejectNext = true } }
}
