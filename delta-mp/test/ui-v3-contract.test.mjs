import test from 'node:test'
import assert from 'node:assert/strict'
import { readdir, readFile } from 'node:fs/promises'
import { join } from 'node:path'

const root = new URL('../', import.meta.url)
const read = path => readFile(new URL(path, root), 'utf8')

async function walk(dir, extList) {
  const entries = await readdir(dir, { withFileTypes: true })
  const files = []
  for (const entry of entries) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) {
      files.push(...(await walk(full, extList)))
    } else if (extList.some(ext => entry.name.endsWith(ext))) {
      files.push(full)
    }
  }
  return files
}

test('V3 Req 1: tabbar SVGs are unified pure monochrome linear icons without gray strokes', async () => {
  const tabbarDir = new URL('static/tabbar', root).pathname.replace(/^\/([A-Za-z]:)/, '$1')
  const svgs = await walk(tabbarDir, ['.svg'])
  assert.ok(svgs.length >= 20, 'expected all tabbar SVGs to exist')
  for (const file of svgs) {
    const content = await readFile(file, 'utf8')
    assert.match(content, /viewBox="0 0 24 24"/, `${file} must use 24x24 viewBox`)
    assert.match(content, /stroke-linecap="round"/, `${file} must use round stroke caps`)
    assert.doesNotMatch(content, /#7b7f86|#8a8f98|#999999/i, `${file} must not use gray strokes`)
    if (file.endsWith('-active.svg')) {
      assert.match(content, /stroke="#ffffff"/i, `${file} active icon must be pure white for solid pill`)
    } else {
      assert.match(content, /stroke="#171719"/i, `${file} inactive icon must be pure black`)
    }
  }
})

test('V3 Req 2 & 6: light and dark theme tokens match monochrome iOS palette and responsive gutters', async () => {
  const light = await read('styles/default-2026.scss')
  const dark = await read('styles/dark.scss')
  assert.match(light, /--bg:\s*#F5F5F6/i)
  assert.match(light, /--primary:\s*#171719/i)
  assert.match(light, /--danger:\s*#AE3838/i)
  assert.match(light, /@media\s*\(max-width:\s*360px\)/)
  assert.match(dark, /--bg:\s*#111113/i)
  assert.match(dark, /--surface:\s*#202022/i)
  assert.match(dark, /--primary:\s*#F7F7F8/i)
  assert.match(dark, /--onprimary:\s*#18181A/i)
  assert.match(dark, /--danger:\s*#FF9C99/i)
})

test('V3 Req 3: Mine, Settings and Player Workbench use divider-free grouped cards and 3-tile appearance switcher', async () => {
  const mine = await read('pages/mine/index.vue')
  const settings = await read('pages/mine/services.vue')
  const playerMine = await read('pages-player/mine/index.vue')

  assert.doesNotMatch(mine, /border-bottom:\s*1rpx/, 'mine/index.vue must be divider-free')
  assert.doesNotMatch(settings, /border-bottom:\s*1rpx/, 'mine/services.vue must be divider-free')
  assert.doesNotMatch(playerMine, /border-bottom:\s*1rpx/, 'pages-player/mine/index.vue must be divider-free')

  assert.match(settings, /浅色/)
  assert.match(settings, /深色/)
  assert.match(settings, /跟随站点/)
  assert.match(settings, /svc-sun\.svg/)
  assert.match(settings, /svc-moon\.svg/)
})

test('V3 Req 4: zero green action/status colors and all switches use monochrome #171719', async () => {
  const greenPattern = /#07c160|#347a5b|#2d9a67|#52c41a|#8ddbb2|#16794b|#2d7a56|#1f7a4d|#04be02/i
  const dirs = ['pages', 'pages-player', 'components']
  const files = []
  for (const dir of dirs) {
    const fullDir = new URL(dir, root).pathname.replace(/^\/([A-Za-z]:)/, '$1')
    files.push(...(await walk(fullDir, ['.vue'])))
  }
  const extraFiles = [
    new URL('utils/constants.js', root).pathname.replace(/^\/([A-Za-z]:)/, '$1'),
    new URL('styles/default-2026.scss', root).pathname.replace(/^\/([A-Za-z]:)/, '$1'),
    new URL('styles/dark.scss', root).pathname.replace(/^\/([A-Za-z]:)/, '$1'),
    new URL('styles/monochrome.scss', root).pathname.replace(/^\/([A-Za-z]:)/, '$1')
  ]

  for (const file of [...files, ...extraFiles]) {
    const content = await readFile(file, 'utf8')
    assert.doesNotMatch(content, greenPattern, `${file} must not contain legacy green action/status color`)
    const switchTags = content.match(/<switch\b[^>]*>/g) || []
    for (const tag of switchTags) {
      assert.match(tag, /color="#171719"/, `${file} switch must specify monochrome color="#171719": ${tag}`)
    }
  }
})

test('V3 Req 5: pre-paint theme guard, FLIP shared transition fallback, and accessible announcement dialog focus', async () => {
  const html = await read('index.html')
  const transition = await read('utils/shared-transition.mjs')
  const home = await read('pages/index/index.vue')
  const loadFeedback = await read('components/LoadFeedback.vue')

  assert.match(html, /h5-theme-preference/)
  assert.match(html, /setAttribute\('data-theme'/)
  assert.match(transition, /animate\?\.\(/)
  assert.match(home, /role="dialog"/)
  assert.match(home, /aria-modal="true"/)
  assert.match(home, /aria-labelledby="notice-popup-heading"/)
  assert.match(home, /preventScroll:\s*true/)
  assert.match(loadFeedback, /variant/)
  assert.match(loadFeedback, /aspect-ratio:\s*16\s*\/\s*9/)
})
