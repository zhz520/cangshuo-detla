// npm run build && npm run check:bundle [-- path/to/dist]
// Inspect the *rendered* module graph, then match it to the files being served.
// npm ls describes installation (including required peers), not this graph.
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { readdirSync, readFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { build } from 'vite'

const root = fileURLToPath(new URL('..', import.meta.url))
const dist = resolve(process.argv[2] ?? join(root, 'dist'))
const result = await build({ root, mode: 'production', logLevel: 'error', build: { write: false } })
const output = [result].flat().flatMap(r => r.output)
const files = new Set(output.map(({ fileName }) => fileName))
const chunks = new Set()
const frameworks = Object.fromEntries(['@vue/runtime-core', '@vue/runtime-dom', 'vue-router', 'pinia', 'dompurify', 'qrcode']
  .map(name => [name, { modules: 0, renderedLength: 0 }]))
const debugModules = new Set(), externalImports = new Set()
for (const chunk of output) {
  if (chunk.type !== 'chunk') continue
  chunks.add(chunk.fileName)
  assert.ok(Buffer.from(chunk.code).equals(readFileSync(join(dist, chunk.fileName))), 'Dist chunk differs: ' + chunk.fileName)
  for (const id of [...chunk.imports, ...chunk.dynamicImports]) if (!files.has(id)) externalImports.add(id)
  for (const [id, { renderedLength }] of Object.entries(chunk.modules)) {
    const pkg = id.replaceAll('\\', '/').split('/node_modules/').at(-1).match(/^(@[^/]+\/[^/]+|[^/]+)/)?.[0]
    if (pkg?.startsWith('@vue/devtools')) debugModules.add(pkg)
    if (Object.hasOwn(frameworks, pkg)) {
      frameworks[pkg].modules++
      frameworks[pkg].renderedLength += renderedLength
    }
  }
}
const scripts = readdirSync(dist, { recursive: true }).map(p => p.replaceAll('\\', '/')).filter(p => /\.[cm]?js$/.test(p))
for (const file of scripts) {
  const bytes = readFileSync(join(dist, file))
  if (!chunks.has(file)) assert.ok(bytes.equals(readFileSync(join(root, 'public', file))), 'Unexpected JS: ' + file)
  assert.doesNotMatch(bytes.toString('utf8'), /@vue\/devtools|__VUE_DEVTOOLS_GLOBAL_HOOK__|__VUE_DEVTOOLS_KIT__/, file)
}
console.log(JSON.stringify({ indexSha256: createHash('sha256').update(readFileSync(join(dist,'index.html'))).digest('hex'),
  verifiedChunks: chunks.size, servedScripts: scripts.length, frameworks, debugModules: [...debugModules],
  externalImports: [...externalImports] }, null, 2))
assert.ok(chunks.size > 0 && Object.values(frameworks).every(f => f.renderedLength > 0), 'Missing browser runtime modules')
assert.equal(debugModules.size, 0, 'Debug modules in production')
assert.equal(externalImports.size, 0, 'Unbundled imports in static entry or lazy chunks')
