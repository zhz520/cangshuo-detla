import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

const read = path => readFile(new URL('../' + path, import.meta.url), 'utf8')

test('headers share V3 restrained title hierarchy and a vector back icon', async () => {
  const header = await read('components/ScreenHeader.vue')
  const theme = await read('styles/default-2026.scss')
  assert.match(header, /header-back\.svg/)
  assert.match(header, /font-size:\s*46rpx/)
  assert.match(header, /font-size:\s*32rpx/)
  assert.match(theme, /--store-title-size:\s*46rpx/)
  assert.match(theme, /--store-nav-title-size:\s*32rpx/)
  assert.match(theme, /--store-icon-size:\s*42rpx/)
})

test('homepage banner copy only comes from admin-configured fields', async () => {
  const home = await read('pages/index/index.vue')
  assert.match(home, /title: item\?\.title \|\| ''/)
  assert.match(home, /subtitle: item\?\.subtitle \|\| ''/)
  assert.match(home, /button: item\?\.buttonText \|\| ''/)
  assert.doesNotMatch(home, /storefront \? heroSubtitle/)
})

test('product image slots lock a unified 16:9 ratio without aspect jump', async () => {
  const card = await read('components/ProductCard.vue')
  const list = await read('pages/product/list.vue')
  const detail = await read('pages/product/detail.vue')
  const category = await read('pages/category/index.vue')
  const bubble = await read('components/ChatBubble.vue')
  assert.match(card, /aspect-ratio:\s*16\s*\/\s*9/)
  assert.match(card, /coverMode:\s*\{\s*type:\s*String,\s*default:\s*'aspectFill'\s*\}/)
  assert.match(list, /aspect-ratio:\s*16\s*\/\s*9/)
  assert.match(detail, /aspect-ratio:\s*16\s*\/\s*9/)
  assert.match(detail, /mode="aspectFill"/)
  assert.match(detail, /media-viewer/)
  assert.match(category, /aspect-ratio:\s*16\s*\/\s*9/)
  assert.match(bubble, /width:\s*180rpx/)
  assert.match(bubble, /height:\s*120rpx/)
})

test('closed customer-service sessions expose a single rating flow', async () => {
  const room = await read('pages/chat/room.vue')
  const api = await read('api/chat.js')
  assert.match(api, /closeChatSession/)
  assert.match(api, /rateChatSession/)
  assert.match(room, /sessionStatus === 'CLOSED'/)
  assert.match(room, /评价本次客服服务/)
  assert.match(room, /submitRating/)
})

test('agreement pages read the admin content instead of embedding copy', async () => {
  const user = await read('pages/agreement/user.vue')
  const privacy = await read('pages/agreement/privacy.vue')
  const about = await read('pages/agreement/about.vue')
  const document = await read('components/ContentDocument.vue')
  assert.match(user, /type="user_agreement"/)
  assert.match(privacy, /type="privacy_policy"/)
  assert.match(about, /type="about_us"/)
  assert.match(document, /getContentByKey/)
})

test('missing avatars fall back to the DELTA default image', async () => {
  const image = await read('components/AppImage.vue')
  const mine = await read('pages/mine/index.vue')
  const chat = await read('components/ChatBubble.vue')
  assert.match(image, /fallback: \{ type: String, default: '\/static\/icons\/图片\.svg' \}/)
  assert.match(mine, /delta-default-avatar\.png/)
  assert.match(chat, /fallback="\/static\/images\/delta-default-avatar\.png"/)
})
