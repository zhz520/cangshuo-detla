import { readFileSync } from 'node:fs'
import { runInNewContext } from 'node:vm'
import { afterEach, expect, it, vi } from 'vitest'
import { cacheSiteTitle, siteTitle, storefrontBrowserTitle } from '../src/app/siteTitle'

const read = (path: string) => readFileSync(new URL(path, import.meta.url), 'utf8')
const html = read('../index.html')
const staticTitle = html.match(/<title>([^<]*)<\/title>/)![1]
const entry = read('../public/entry-shell.js')
const host = 'store.test:8443'

function boot(storage: Pick<Storage, 'getItem'>, currentHost = host, serverTitle?: string) {
  const document = {
    title: serverTitle ?? staticTitle,
    documentElement: { hasAttribute: (name: string) => name === 'data-home-ssr' && serverTitle !== undefined },
    querySelector: () => null,
  }
  runInNewContext(entry, { document, localStorage: storage, location: { pathname: '/login', host: currentHost }, matchMedia: () => ({ matches: false }) })
  return document.title
}

function cache() {
  const entries = new Map<string, string>()
  const storage = {
    getItem: (key: string) => entries.get(key) ?? null,
    setItem: (key: string, value: string) => entries.set(key, value),
    removeItem: (key: string) => entries.delete(key),
  }
  vi.stubGlobal('location', { host })
  vi.stubGlobal('localStorage', storage)
  return { storage, entries }
}

afterEach(() => vi.unstubAllGlobals())

it('has a neutral cold/no-JS title and runs the classic hint ahead of CSS and the app', () => {
  expect(staticTitle).toBe('电竞服务')
  expect(html.indexOf('src="/entry-shell.js"')).toBeLessThan(html.indexOf('rel="stylesheet"'))
  expect(boot({ getItem: () => null })).toBe(staticTitle)
})

it('warms only the current host (including port) and clears a removed name', () => {
  const { storage, entries } = cache()
  cacheSiteTitle('  海风电竞  ')
  expect([...entries.values()]).toEqual(['海风电竞'])
  expect(boot(storage)).toBe('海风电竞')
  expect(boot(storage, 'other.test:8443')).toBe(staticTitle)
  expect(boot(storage, 'store.test:8444')).toBe(staticTitle)
  cacheSiteTitle('  ')
  expect(boot(storage)).toBe(staticTitle)
  expect(entries.size).toBe(0)
})

it('preserves the current SSR title over the old client hint', () => {
  const { storage } = cache()
  cacheSiteTitle('旧名称')
  expect(boot(storage, host, '服务端站名')).toBe('服务端站名')
  expect(boot(storage, host, staticTitle)).toBe(staticTitle)
})

it('treats blocked storage as optional and still composes neutral or live titles', () => {
  const blocked = () => { throw new Error('storage unavailable') }
  vi.stubGlobal('localStorage', { getItem: blocked, setItem: blocked, removeItem: blocked })
  vi.stubGlobal('location', { host })
  expect(boot({ getItem: blocked })).toBe(staticTitle)
  expect(() => cacheSiteTitle('新名称')).not.toThrow()
  expect(() => cacheSiteTitle(undefined)).not.toThrow()
  expect(storefrontBrowserTitle(true, '首页', siteTitle('  新名称  '))).toBe('新名称')
  expect(storefrontBrowserTitle(false, '登录', siteTitle('新名称'))).toBe('登录 · 新名称')
  expect(storefrontBrowserTitle(false, ' ', siteTitle(undefined))).toBe(staticTitle)
  expect(storefrontBrowserTitle(false, '服务维护', siteTitle(undefined))).toBe('服务维护 · 电竞服务')
})

it('renders each request’s real site name in the SSR head as text and keeps a neutral missing-name fallback', async () => {
  const { renderHome } = await import('../src/ssr/entry-server')
  const template = html.replace('data-home-module=""', 'data-home-module="" data-home-deps="/assets/HomeView-test.css"')
  const render = (site_name?: string) => renderHome({
    template, bootstrap: { site: { age_confirmation_enabled: 'false', site_name }, banners: [], categories: [], products: [] },
  })
  const [first, second, blank, missing] = await Promise.all([render('  海风 & <青云>  '), render('远山电竞'), render(' '), render()])
  const title = (doc: string) => doc.match(/<title>([^<]*)<\/title>/)?.[1]
  expect(title(first)).toBe('海风 &amp; &lt;青云&gt;')
  expect(title(second)).toBe('远山电竞')
  expect(title(blank)).toBe(staticTitle)
  expect(title(missing)).toBe(staticTitle)
  const escaped = await render('示例 $& </title><meta name="not-a-real-tag">')
  expect(title(escaped)).toBe('示例 $&amp; &lt;/title&gt;&lt;meta name="not-a-real-tag"&gt;')
  expect(escaped.split('</head>')[0]).not.toContain('<meta name="not-a-real-tag">')
})
