// From delta-admin-ui: npm run build && node test/admin-entry-budget-browser.mjs [dist]
// Uses the same QA_PLAYWRIGHT_MODULE / PLAYWRIGHT_CHROMIUM_EXECUTABLE as admin-routes-browser.
// One Chromium, sequential cold contexts. ENTRY_REPORT optionally writes the per-case byte counts.
import assert from 'node:assert/strict'
import { stat, writeFile } from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { assertResolvedComponents, origin, serveDist, session } from './admin-routes-browser-fixture.mjs'
import { entryOptions, entryReady } from './dashboard-entry-fixture.mjs'

const limit = 650_000
const dist = path.resolve(process.argv[2] || fileURLToPath(new URL('../dist', import.meta.url)))
const mod = process.env.QA_PLAYWRIGHT_MODULE || process.env.PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(mod) ? pathToFileURL(mod).href : mod)
const browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
const samples = [], sizes = new Map()
async function size(file) {
  if (!sizes.has(file)) sizes.set(file, (await stat(path.join(dist, file))).size)
  return sizes.get(file)
}

async function measure(h5, auth, theme, encoding) {
  const { ctx, page, issues } = await session(browser, entryOptions(h5, auth, theme))
  try {
    const cdp = await ctx.newCDPSession(page)
    await cdp.send('Network.enable')
    await cdp.send('Network.setCacheDisabled', { cacheDisabled: true })
    const responses = new Map()
    page.on('response', res => {
      const h = res.headers(), u = new URL(res.url())
      if (/\.(?:m?js|css)$/i.test(u.pathname) || /javascript|text\/css/i.test(h['content-type'] || ''))
        responses.set(res.url(), h['content-encoding'] || 'identity')
    })
    const prefix = h5 ? '/h5' : ''
    await page.goto(origin + (prefix || '/'), { waitUntil: 'networkidle' })
    const destination = prefix + (auth === 'anonymous' ? '/login' : '/dashboard')
    await page.waitForURL(url => url.origin === origin && url.pathname === destination)
    assert.equal(new URL(page.url()).pathname, destination)
    await entryReady(page, { h5, auth, theme })
    await page.waitForLoadState('networkidle')
    await assertResolvedComponents(page)
    assert.equal(await page.locator('.app-route-error,.site-config-error,.load-feedback--error').count(), 0)
    assert.deepEqual([...issues], [])
    const timings = await page.evaluate(() => performance.getEntriesByType('resource').map(
      ({ name, decodedBodySize, encodedBodySize }) => [name, decodedBodySize, encodedBodySize]))
    const seen = new Set()
    let raw = 0, body = 0, requests = 0
    for (const [url, decoded, encoded] of timings) {
      if (!responses.has(url)) continue
      const u = new URL(url), file = u.pathname.slice(1)
      assert.equal(u.origin, origin)
      // Only immutable built assets have sidecars. Mutable public scripts stay identity.
      const actual = file.startsWith('assets/') ? encoding : 'identity'
      assert.equal(responses.get(url), actual, file)
      assert.equal(decoded, await size(file), file)
      assert.equal(encoded, await size(file + ({ identity: '', gzip: '.gz', br: '.br' })[actual]), file)
      seen.add(url); requests++; raw += decoded; body += encoded
    }
    assert.ok(requests > 0 && seen.size === responses.size, 'missing resource timing for a JS/CSS response')
    return { destination, auth, theme, encoding, requests, raw, body }
  } finally { await ctx.close() }
}
try {
  for (const encoding of ['identity', 'gzip', 'br']) {
    const close = await serveDist(dist, { encoding })
    try {
      for (const theme of ['default', 'dark', 'neumorphism'])
        for (const h5 of [false, true])
          for (const auth of ['anonymous', 'admin', 'cs', 'demo']) samples.push(await measure(h5, auth, theme, encoding))
    } finally { await close() }
  }
} finally { await browser.close() }
if (process.env.ENTRY_REPORT)
  await writeFile(process.env.ENTRY_REPORT, JSON.stringify({ limit, samples }, null, 2) + '\n')
for (const mobile of [false, true]) {
  const rows = samples.filter(s => s.destination.startsWith('/h5/') === mobile)
  const max = (key, mode) => Math.max(...rows.filter(s => !mode || s.encoding === mode).map(s => s[key]))
  console.log('%s: %d cold samples; max raw=%d/%d B, gzip body=%d B, br body=%d B',
    mobile ? '/h5' : 'PC', rows.length, max('raw'), limit, max('body', 'gzip'), max('body', 'br'))
}
const over = samples.find(s => s.raw > limit)
assert.ok(!over, 'raw JS+CSS budget exceeded: ' + JSON.stringify(over))
