import assert from 'node:assert/strict'
import test from 'node:test'
import { readFileSync, readdirSync } from 'node:fs'
import { pendingReads, withPageRead } from '../src/utils/loading-feedback.js'
import { createRequestClient } from '../src/utils/request-client.js'

test('foreground reads belong only to their captured page; writes have an independent counter', async () => {
  const calls = [], active = []
  const client = createRequestClient(c => new Promise((resolve, reject) => calls.push({ resolve, reject })), c => c.url,
    { start: () => active.push(1), finish: () => active.pop() })
  const a = withPageRead('/a', () => client.get('a')), b = withPageRead('/b', () => client.get('b'))
  const c = withPageRead('/a', () => client.get('c'))
  assert.deepEqual([...pendingReads], [['/a', 2], ['/b', 1]])
  assert.equal(active.length, 0)
  const write = client.post('write', {})
  calls[1].resolve(); await b
  calls[2].reject(Error('offline')); await assert.rejects(c, /offline/)
  assert.deepEqual([...pendingReads], [['/a', 1]])
  assert.equal(active.length, 1)
  calls[0].resolve(); await a
  calls[3].resolve(); await write
  assert.equal(pendingReads.size, 0); assert.equal(active.length, 0)
})

test('staff views never opt into a fullscreen loading service or directive', () => {
  const root = new URL('../src/', import.meta.url)
  for (const file of readdirSync(root, { recursive: true }).filter(f => /\.(?:vue|[jt]s)$/.test(f))) {
    assert.doesNotMatch(readFileSync(new URL(file.replaceAll('\\', '/'), root), 'utf8'),
      /v-loading(?:\.[\w-]+)*\.(?:fullscreen|body)\b|ElLoading\s*\.\s*service\s*\(/, file)
  }
})
