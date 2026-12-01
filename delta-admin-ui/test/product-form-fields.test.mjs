import assert from 'node:assert/strict'
import test from 'node:test'
import { readFile } from 'node:fs/promises'

const form = await readFile(new URL('../src/views/product/ProductForm.vue', import.meta.url), 'utf8')

test('product form edits service content and rich detail as separate fields', () => {
  assert.match(form, /v-model="form\.serviceContent"/)
  assert.match(form, /v-model="form\.detail"/)
  assert.doesNotMatch(form, /v-model="form\.description"/)
  assert.match(form, /description: form\.detail/)
})

test('upload guidance separates the cover and configurable detail media', () => {
  assert.match(form, /商品封面推荐 16:9（建议 1600×900，最低 960×540）/)
  assert.match(form, /详情图默认 16:9 居中裁切，可单独设置/)
  assert.match(form, /<ProductDetailMediaEditor[^>]+v-model="form\.detailMedia"/)
})
