import assert from 'node:assert/strict'
import { register } from 'node:module'
import test from 'node:test'
import { buildInventory } from '../../deploy/qa/theme-route-inventory.mjs'
import { buildNavigation } from '../src/utils/navigation.js'
import { buildMobileNavigationSections } from '../src/utils/mobile-navigation.js'
import { permissionFor } from '../src/utils/permission-policy.js'
import { isAnonymousReview, newReviewFilters, reviewDraft, reviewImages, reviewPayload, reviewSearchParams } from '../src/views/review/service-review-model.js'

const moduleURL = code => 'data:text/javascript,' + encodeURIComponent(code)
const transport = moduleURL('export default config => config')
register(moduleURL(`export function resolve(s,c,n){return n(s==='@/utils/request'?${JSON.stringify(transport)}:s,c)}`), import.meta.url)
const api = await import('../src/api/reviews.js')
const players = await import('../src/api/players.js')

test('staff review filters retain false, identifiers and ISO local times', () => {
  const filters = { ...newReviewFilters(), productId: '9007199254740993', playerId: 7, rating: 4, anonymous: false,
    keyword: ' 边缘词 ', startTime: '2026-12-01T23:05', endTime: '2026-12-02T08:00:15' }
  const params = { pageNum: 2, pageSize: 10, productId: '9007199254740993', playerId: '7', rating: 4, anonymous: false,
    keyword: '边缘词', startTime: '2026-12-01T23:05:00', endTime: '2026-12-02T08:00:15' }
  assert.deepEqual(reviewSearchParams(filters, 2), params)
  assert.deepEqual(api.adminReviewList(params, { silent: true }), { url: '/admin/review/list', method: 'get', params, silent: true })
  assert.deepEqual(Object.entries(reviewSearchParams(newReviewFilters(), 1)).filter(([, value]) => value !== undefined), [['pageNum', 1], ['pageSize', 10]])
})

test('review editor defaults public, sends a full write body and keeps unchanged historical media intact', () => {
  assert.equal(reviewDraft().anonymous, false)
  assert.equal(isAnonymousReview(0), false)
  assert.equal(isAnonymousReview(1), true)
  const image = '/file/2026/12/01/abcdefabcdefabcdefabcdefabcdefaf.png'
  const other = '/file/2026/12/01/bcdefabcdefabcdefabcdefabcdefafa.jpg'
  const row = { productId: 3, playerId: 4, userId: 0, displayNickname: ' 合成昵称 ', rating: 5,
    content: ' 合成内容 ', images: `${image},https://example.invalid/legacy.png`, anonymous: true, createdAt: '2026-12-01 23:59:23' }
  assert.deepEqual(reviewImages(JSON.stringify([image, image, 'javascript:alert(1)', '/file/.private/a.png', '/file/../a.png', other])), [image, other])
  assert.deepEqual(reviewImages('[bad'), [])
  const draft = reviewDraft(row)
  assert.deepEqual(draft.images, [image])
  const same = reviewPayload(draft, row)
  assert.equal(same.images, row.images)
  const updated = reviewPayload({ ...draft, images: [image, other] }, row)
  assert.deepEqual(updated, { productId: '3', playerId: '4', userId: null, displayNickname: '合成昵称', rating: 5,
    content: '合成内容', images: JSON.stringify([image, other]), anonymous: true, createdAt: '2026-12-01T23:59:23' })
  assert.deepEqual(api.adminReviewCreate(updated), { url: '/admin/review', method: 'post', data: updated })
  assert.deepEqual(api.adminReviewUpdate(8, updated), { url: '/admin/review/8', method: 'put', data: updated })
  assert.deepEqual(api.adminReviewDelete(8), { url: '/admin/review/8', method: 'delete' })
  assert.deepEqual(api.adminReviewBatchDelete([8, 9]), { url: '/admin/review/batch-delete', method: 'post', data: { ids: [8, 9] } })
  assert.equal(players.adminReviewList, api.adminReviewList)
  assert.equal(players.adminReviewDelete, api.adminReviewDelete)
})

test('both route aliases preserve staff roles and both menus place reviews under Orders and After-sales', async () => {
  const { routes: { admin } } = await buildInventory()
  for (const prefix of ['', '/h5']) {
    const route = admin.find(route => route.path === `${prefix}/order/reviews`)
    assert.equal(route.component, '@/views/review/ServiceReviewList.vue')
    assert.deepEqual(route.roleRequirements, [['admin', 'cs'], ['admin', 'cs']])
  }
  const routes = [{ path: '/order', meta: { roles: ['admin', 'cs'] }, children: [
    { path: 'reviews', meta: { title: '服务评价', roles: ['admin', 'cs'] } }
  ] }]
  for (const role of ['admin', 'cs']) {
    const groups = buildNavigation(routes, role, () => false)
    const group = groups.flatMap(section => section.items).find(item => item.title === '订单与售后')
    assert.equal(group.children[0].path, '/order/reviews')
    assert.equal(buildMobileNavigationSections(groups)[0].items[0].route, '/order/reviews')
  }
  for (const role of ['user', 'player']) assert.deepEqual(buildNavigation(routes, role, () => true), [])
  assert.equal(permissionFor('/order/reviews'), null)
  assert.equal(permissionFor('/order/list'), 'order.read')
})
