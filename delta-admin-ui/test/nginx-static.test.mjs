import test from 'node:test'
import assert from 'node:assert/strict'
import {mkdtempSync, readFileSync, rmSync, writeFileSync} from 'node:fs'
import {tmpdir} from 'node:os'
import {join} from 'node:path'
import {spawnSync} from 'node:child_process'
import {fileURLToPath} from 'node:url'

const config = readFileSync(new URL('../nginx.conf', import.meta.url), 'utf8')

test('standalone H5 compresses the public shell and compiled assets even without sidecars', () => {
  // Do not turn on response compression for tenant JSON, authentication, WS or file proxies.
  const staticOnly = /location (?:\^~ \/assets\/|= \/index\.html) \{([^}]+)\}/g
  const blocks = [...config.matchAll(staticOnly)]
  assert.equal(blocks.length, 2)
  for (const [, body] of blocks) assert.match(body, /\bgzip on;/)
  assert.doesNotMatch(config.replace(staticOnly, ''), /\bgzip on;/)
  assert.match(config, /gzip_types [^;]*application\/javascript[^;]*;/)
  assert.match(config, /gzip_types [^;]*text\/css[^;]*;/)
  assert.match(config, /gzip_vary on;/)
})

test('missing static assets return 404 instead of the SPA HTML fallback', () => {
  assert.match(config, /location \^~ \/assets\/ \{[\s\S]*?try_files \$uri =404;/)
  assert.match(config, /location \^~ \/static\/ \{[\s\S]*?try_files \$uri =404;/)
  for (const text of [config, mountedConfig]) {
    assert.match(text, /map \$uri \$delta_entry_cache_control \{/)
    for (const file of ['index.html', 'instance-config.js', 'entry-title.js', 'admin-boot.js', 'mobile-redirect.js'])
      assert.ok(text.includes('/' + file + ' "no-cache, no-store, must-revalidate";'), file)
    assert.match(text, /add_header Cache-Control \$delta_entry_cache_control always;/)
  }
})

const mountedConfig = readFileSync(new URL('../../deploy/baota/nginx.conf', import.meta.url), 'utf8')
const healthScript = fileURLToPath(new URL('../docker-healthcheck.js', import.meta.url))

test('image and bind-mounted configs never serve cached SPA HTML at the build identity URL', () => {
  for (const text of [config, mountedConfig]) {
    const location = text.match(/location = \/cangshuo-version\.json\s*\{([^}]+)\}/)?.[1]
    assert.match(location ?? '', /try_files \$uri =404;/)
    assert.match(location ?? '', /expires -1;/)
    assert.match(text, /gzip_static on;/)
    assert.ok(text.includes('location ~* \\.json$ {'))
    for (const prefix of ['api','file','ws']) assert.ok(text.includes('location ^~ /'+prefix+'/ {'))
  }
})

test('native probe requires this component, a release version and a full build digest', t => {
  const dir = mkdtempSync(join(tmpdir(), 'delta-probe-'))
  t.after(() => rmSync(dir, {recursive:true,force:true}))
  const expected = join(dir, 'expected.json')
  for (const component of ['admin', 'h5']) {
    const meta = { component, version: '1.2.3', buildId: 'ab'.repeat(32) }
    writeFileSync(expected, JSON.stringify(meta))
    const probe = body => spawnSync(process.execPath, [healthScript, component, expected], {
      env: { ...process.env, DELTA_META: body }, stdio: 'ignore'
    }).status
    assert.equal(probe(JSON.stringify(meta)), 0)
    for (const body of ['<html></html>', '', 'null', JSON.stringify({...meta, buildId:'development'}),
      JSON.stringify({...meta, buildId:'00'.repeat(32)}), JSON.stringify({...meta, version:'9.9.9'}),
      JSON.stringify({...meta, component:component === 'h5' ? 'admin' : 'h5'}), JSON.stringify({...meta, version:1})]) {
      assert.notEqual(probe(body), 0)
    }
  }
})

test('Docker allowlists include the Vite build helpers imported by each frontend', () => {
  for (const [folder, vite] of [['delta-admin-ui','vite.config.js'], ['delta-h5','vite.config.ts']]) {
    const dir = new URL('../../' + folder + '/', import.meta.url)
    const configText = readFileSync(new URL(vite,dir), 'utf8')
    const allow = readFileSync(new URL('Dockerfile.dockerignore',dir), 'utf8').split(/\r?\n/)
    for (const [,request] of configText.matchAll(/from\s+['"](\.\/[^'"]+)['"]/g)) {
      const path = folder + '/' + request.slice(2)
      assert.ok(allow.some(rule => rule === '!'+path ||
        (rule.startsWith('!') && rule.endsWith('/**') && path.startsWith(rule.slice(1,-2)))),
        'build helper excluded from Docker context: '+path)
    }
  }
})
