import assert from 'node:assert/strict'
import { mkdtemp, mkdir, rm, unlink, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import test from 'node:test'
import { gzipSync, brotliCompressSync } from 'node:zlib'
import { checkPrecompressed } from './check_precompressed.mjs'

async function bundle(t) {
  const dir = await mkdtemp(join(tmpdir(), 'delta-precompress-'))
  t.after(() => rm(dir, { recursive: true, force: true }))
  await mkdir(join(dir, 'assets'))
  await writeFile(join(dir, 'index.html'), '<!doctype html>')
  const asset = join(dir, 'assets', 'entry.js')
  const raw = Buffer.from('const app = 1;')
  await writeFile(asset, raw)
  await writeFile(asset + '.gz', gzipSync(raw))
  await writeFile(asset + '.br', brotliCompressSync(raw))
  return { dir, asset, raw }
}

test('counts the actual raw, gzip and Brotli bytes separately', async t => {
  const { dir, raw } = await bundle(t)
  assert.deepEqual(await checkPrecompressed(dir), {
    files: 1, rawBytes: raw.length, gzBytes: gzipSync(raw).length, brBytes: brotliCompressSync(raw).length
  })
})
test('rejects wrong bytes even when both representations decompress and have the same length', async t => {
  const { dir, asset } = await bundle(t)
  await writeFile(asset + '.br', brotliCompressSync('const app = 2;'))
  await assert.rejects(checkPrecompressed(dir), /Stale sidecar/)
})
test('rejects absent and orphaned copies or a compressed mutable config', async t => {
  const { dir, asset } = await bundle(t)
  await writeFile(join(dir, 'instance-config.js.gz'), gzipSync('old config'))
  await assert.rejects(checkPrecompressed(dir), /Unexpected or orphaned/)
  await unlink(join(dir, 'instance-config.js.gz'))
  await unlink(asset + '.gz')
  await assert.rejects(checkPrecompressed(dir), /Missing assets\/entry.js.gz/)
  await unlink(asset)
  await assert.rejects(checkPrecompressed(dir), /Unexpected or orphaned/)
})
test('rejects invalid or oversized decompressed representations', async t => {
  const { dir, asset } = await bundle(t)
  await writeFile(asset + '.gz', Buffer.from('not a gzip file'))
  await assert.rejects(checkPrecompressed(dir), /Invalid compressed data/)
  await writeFile(asset + '.gz', gzipSync(Buffer.alloc(4096)))
  await assert.rejects(checkPrecompressed(dir), /Invalid compressed data/)
})
