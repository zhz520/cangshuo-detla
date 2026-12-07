import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'
import ts from 'typescript'
import { normalizePlayerLevelIconUrl, PLAYER_LEVEL_ICON_PRESETS } from '../src/utils/player-level-icons.js'

const text = relative => readFileSync(new URL('../../' + relative, import.meta.url), 'utf8')
const player = 'delta-h5/src/components/player/'
const h5 = text(player + 'PlayerLevelIcon.vue')
const admin = text('delta-admin-ui/src/components/PlayerLevelBadgeIcon.vue')
const java = text('delta-game/delta-player/src/main/java/com/delta/player/service/PlayerLevelIconCodec.java')

test('the backend and both renderers share all 28 preset keys and artwork metadata', () => {
  const source = ts.createSourceFile('PlayerLevelIcon.ts', h5.split('<script setup lang="ts">')[1].split('</script>')[0],
    ts.ScriptTarget.Latest, true)
  const vars = source.statements.filter(ts.isVariableStatement).flatMap(s => Array.from(s.declarationList.declarations))
  const table = vars.find(d => d.name.getText() === 'PRESETS')?.initializer
  assert.ok(table && ts.isObjectLiteralExpression(table))
  const data = JSON.parse(JSON.stringify(runInNewContext('(' + table.getText() + ')')))
  const keys = PLAYER_LEVEL_ICON_PRESETS.map(x => x.key)
  const javaKeys = Array.from(java.match(/BUILTIN_PRESETS = List\.of\(([\s\S]+?)\);/)[1].matchAll(/"([^"]+)"/g), m => m[1])
  assert.equal(new Set(keys).size, 28)
  assert.deepEqual(keys, javaKeys)
  assert.deepEqual(keys.toSorted(), Object.keys(data).toSorted())
  const classic = PLAYER_LEVEL_ICON_PRESETS.filter(x => x.style === 'stroke')
  assert.equal(classic.length, 8)
  assert.ok(classic.every(x => x.key.startsWith('crest_')))
  for (const { key, label: _label, color: _color, ...art } of PLAYER_LEVEL_ICON_PRESETS) {
    assert.deepEqual(art, data[key], key)
  }
  for (const vue of [admin, h5]) {
    const strokeBranch = vue.split("style === 'stroke'")[1].split('<template v-else>')[0]
    assert.equal((strokeBranch.match(/fill="none"/g) || []).length, 2)
    assert.equal((strokeBranch.match(/stroke-width="1.8"/g) || []).length, 2)
    assert.match(vue, /@media \(prefers-reduced-motion: reduce\) \{[\s\S]*?animation: none/)
  }
  const motion = vue => [...vue.matchAll(/\.lvl-motion-([a-z]+) \{\s*animation: [\w-]+ ([^;]+);/g)]
    .map(([, key, css]) => [key, css])
  const keyframes = vue => [...vue.matchAll(/@keyframes [\w-]+ \{([\s\S]+?)\n\}/g)].map(([, body]) => body.trim())
  assert.deepEqual(motion(admin), motion(h5))
  assert.deepEqual(keyframes(admin), keyframes(h5))
})

test('icon preview policy is the same in both clients and does not rewrite unsafe URLs', () => {
  const exports = {}
  runInNewContext(ts.transpileModule(text(player + 'playerLevelIconUrl.ts'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 }
  }).outputText, { exports, URL })
  const blocked = [
    '/api/asset.png', '/file/.private/not-public.png', '/file/2026/12/07/a.svg',
    '/file/a.png?x=1', '//cdn.example.com/icons/a.png', 'http://cdn.example.com/icons/a.png',
    'https://user@cdn.example.com/a.png', 'https://cdn.example.com/%46ile/a.png',
    'https://cdn.example.com/icons/../a.png', 'https://cdn.example.com/icons/%2e%2e/a.png',
    'https://cdn.example.com/icons/%252ea.png', 'https://cdn.example.com/icons%2fa.png',
    'https://cdn.example.com/icons/.private;/a.png', 'https://cdn.example.com/icons/%ff.png',
    'https://cdn.example.com/a.png' + 'x'.repeat(512)
  ]
  for (const verify of [normalizePlayerLevelIconUrl, exports.normalizePlayerLevelIconUrl]) {
    for (const raw of blocked) assert.equal(verify(raw), '', raw)
    for (const raw of ['/file/legacy.PNG', '/file/2026/12/07/icon.png',
      '/file/my-site/2026/12/07/icon.webp', 'https://cdn.example.com/i/a%20b.png?v=2']) {
      assert.equal(verify(raw), raw)
    }
    assert.equal(verify(null), '')
  }
})
