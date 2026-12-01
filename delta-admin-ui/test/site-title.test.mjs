import { readFileSync } from 'node:fs'
import { runInNewContext } from 'node:vm'
import test from 'node:test'
import assert from 'node:assert/strict'
import { adminBrowserTitle, cacheAdminTitle } from '../src/utils/site-title.js'

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8')
const html = read('../index.html')
const staticTitle = html.match(/<title>([^<]*)<\/title>/)[1]
const entry = read('../public/entry-title.js')
const host = 'admin.test:8443'

function boot(storage, currentHost = host) {
  const document = { title: staticTitle }
  runInNewContext(entry, { document, localStorage: storage, location: { host: currentHost } })
  return document.title
}

function withStorage(storage, fn) {
  const previous = { location: Object.getOwnPropertyDescriptor(globalThis, 'location'), localStorage: Object.getOwnPropertyDescriptor(globalThis, 'localStorage') }
  try {
    Object.defineProperty(globalThis, 'location', { value: { host }, configurable: true })
    Object.defineProperty(globalThis, 'localStorage', { value: storage, configurable: true })
    fn()
  } finally {
    for (const [key, descriptor] of Object.entries(previous)) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor)
      else delete globalThis[key]
    }
  }
}

test('static admin HTML is neutral without JS and on a cold load before Vue', () => {
  assert.equal(staticTitle, '管理后台')
  assert.ok(html.indexOf('src="/entry-title.js"') < html.indexOf('type="module"'))
  assert.equal(boot({ getItem: () => null }), staticTitle)
  assert.equal(adminBrowserTitle('登录', staticTitle), '登录 - 管理后台')
})

test('configured admin title wins; cache warms only the current host and is cleared on removal', () => {
  const cache = new Map()
  const storage = { getItem: key => cache.get(key), setItem: (key, value) => cache.set(key, value), removeItem: key => cache.delete(key) }
  withStorage(storage, () => {
    assert.equal(cacheAdminTitle({ site_admin_title: ' 海风工作台 ', site_name: '海风电竞' }), '海风工作台')
    assert.deepEqual([...cache.values()], ['海风工作台'])
    assert.equal(boot(storage), '海风工作台')
    assert.equal(boot(storage, 'other.test:8443'), staticTitle)
    assert.equal(boot(storage, 'admin.test:8444'), staticTitle)
    assert.equal(cacheAdminTitle({ site_admin_title: ' ', site_name: '海风电竞' }), '海风电竞')
    assert.equal(boot(storage), '海风电竞')
    assert.equal(cacheAdminTitle({}), staticTitle)
    assert.equal(boot(storage), staticTitle)
    assert.equal(cache.size, 0)
  })
})

test('storage errors do not prevent neutral or live route titles', () => {
  const blocked = () => { throw new Error('storage unavailable') }
  const storage = { getItem: blocked, setItem: blocked, removeItem: blocked }
  assert.equal(boot(storage), staticTitle)
  withStorage(storage, () => {
    const live = cacheAdminTitle({ site_admin_title: ' 远山后台 ' })
    assert.equal(adminBrowserTitle('登录', live), '登录 - 远山后台')
    assert.equal(adminBrowserTitle('', live), '远山后台')
    assert.equal(cacheAdminTitle({}), staticTitle)
  })
})
