import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { legalTemplates, isBlankContent } from '../src/views/system/legal-templates.js'

const read = path => readFile(new URL('../' + path, import.meta.url), 'utf8')

test('content pages are editable from system management with stable keys', async () => {
  const router = await read('src/router/index.js')
  const navigation = await read('src/utils/navigation.js')
  const page = await read('src/views/system/ContentSettings.vue')
  const api = await read('src/api/system.js')
  assert.match(router, /ContentSettings/)
  assert.match(navigation, /\/system\/content/)
  assert.match(page, /RichTextEditor/)
  assert.match(page, /内容键创建后不能修改/)
  assert.deepEqual(legalTemplates.map(({key, label}) => [key, label]), [
    ['user_agreement', '用户协议'], ['privacy_policy', '隐私政策'], ['about_us', '关于我们'],
  ])
  assert.match(page, /!loading && !loadError && !rows.length/)
  assert.match(page, /\? '编辑' : '创建'\) \+ item.label/)
  assert.match(api, /\/system\/content\/list/)
  assert.match(api, /deleteContentConfig/)
})

test('only a deliberate template action replaces the editor draft, never via opening or saving it', async () => {
  const page = await read('src/views/system/ContentSettings.vue')
  assert.match(page, /v-if="template" native-type="button"[^>]+@click="fillTemplate">填入默认模板/)
  assert.match(page, /function openPreset\([\s\S]*?if \(existing\) return openEdit\(existing\)[\s\S]*?configValue: ''/)
  const fill = page.split('async function fillTemplate()')[1].split('async function save()')[0]
  assert.match(fill, /if \(!isBlankContent\(configValue\)\) \{\s+await ElMessageBox\.confirm/)
  assert.match(fill, /form\.configValue = item\.html/)
  assert.doesNotMatch(fill, /\b(?:save|addContentConfig|updateContentConfig)\(/)
  assert.equal(page.match(/form\.configValue = item\.html/g)?.length, 1)
})

test('default pages use only attribute-free headings and paragraphs with substantive text', () => {
  for (const { key, html } of legalTemplates) {
    assert.match(html, /^(?:<h2>[^<>&]+<\/h2><p>[^<>&]+<\/p>)+$/, key)
    assert.equal(isBlankContent(html), false, key)
  }
})

test('blank detection handles empty editor paragraphs and NBSP without discarding substantive HTML', () => {
  for (const html of [null, '', ' \r\n\t\u00a0\u3000', '<DIV><br /></DIV>', '<p>&nbsp;</p>', '<p><span>\u00a0&#160;&#x00A0;&NBSP;</span></p>']) {
    assert.equal(isBlankContent(html), true, JSON.stringify(html))
  }
  for (const html of ['<p>正常正文&nbsp;</p>', '&lt;p&gt;', '<p id="anchor">&nbsp;</p>', '<p><img src="/file/demo.png"></p>', '<hr>', '<table></table>', '<!-- 保留自定义 -->', '<ſpan> </ſpan>']) {
    assert.equal(isBlankContent(html), false, html)
  }
})

test('content mutations reload the list and cancelled deletion does not issue a request', async () => {
  const page = await read('src/views/system/ContentSettings.vue')
  assert.match(page, /if \(form\.id\) await updateContentConfig\(payload\)[\s\S]*?else await addContentConfig\(payload\)[\s\S]*?await load\(\)/)
  assert.match(page, /await ElMessageBox\.confirm[\s\S]*?catch \{ return \}[\s\S]*?await deleteContentConfig\(row\.id\)[\s\S]*?await load\(\)/)
})
