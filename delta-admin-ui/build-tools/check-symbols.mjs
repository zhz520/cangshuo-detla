import { spawnSync } from 'node:child_process'
import { readdirSync, readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, join, relative } from 'node:path'
import { fileURLToPath } from 'node:url'
import ts from 'typescript'
import { templateSymbols } from './template-symbols.mjs'

const root = fileURLToPath(new URL('../', import.meta.url))
const require = createRequire(import.meta.url)
const diagnostics = []
let vue = 0, script = 0

function scan(dir) {
  for (const entry of readdirSync(dir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name))) {
    const absolute = join(dir, entry.name)
    if (entry.isDirectory()) scan(absolute)
    else if (/\.(?:js|mjs|ts|vue)$/.test(entry.name) && !entry.name.endsWith('.d.ts')) {
      if (!entry.name.endsWith('.vue')) { script++; continue }
      vue++
      const file = relative(root, absolute).replaceAll('\\', '/')
      try {
        for (const error of templateSymbols(readFileSync(absolute, 'utf8'), file)) diagnostics.push(file + ': ' + error)
      } catch (error) { diagnostics.push(file + ': ' + error.message) }
    }
  }
}
scan(join(root, 'src'))
scan(join(root, 'public'))
// Tooling uses the Node/njs host globals, never leak those globals into the
// client pass. Multiple source roots still resolve actual named module exports.
const toolRoots = ['vite.config.js', 'docker-healthcheck.js', ...readdirSync(join(root, 'build-tools'))
  .filter(name => name.endsWith('.mjs')).map(name => 'build-tools/' + name)].map(name => join(root, name))
script += toolRoots.length
const tools = ts.createProgram(toolRoots, {
  allowJs: true, checkJs: true, noEmit: true, skipLibCheck: true,
  target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.NodeNext, types: ['node'],
})
const types = spawnSync(process.execPath,
  [join(dirname(require.resolve('vue-tsc/package.json')), 'bin/vue-tsc.js'), '--project', 'tsconfig.symbols.json', '--pretty', 'false'],
  { cwd: root, encoding: 'utf8', maxBuffer: 24 * 1024 * 1024 })
if (types.error || types.stderr.trim() || ![0, 2].includes(types.status))
  throw new Error('Vue symbol analysis did not complete: ' + (types.error?.message ?? (types.stderr || types.signal)))
// This scope is lexical binding, exports and resolution. Dynamic JS DTO shapes
// are covered by check:api and contract/interaction tests, not implicitly cast.
const symbols = new Set([1117, 2304, 2305, 2306, 2307, 2451, 2440, 2459, 2552, 2614, 2663, 2694, 2724,
  2792, 2834, 2835, 2875, 5097, 6133, 7009, 1128, 1005, 1109, 18004, 18055])
for (const issue of ts.getPreEmitDiagnostics(tools)) {
  if (!issue.file || symbols.has(issue.code)) {
    diagnostics.push(ts.formatDiagnostic(issue, {
      getCurrentDirectory: () => root, getCanonicalFileName: name => name, getNewLine: () => '\n'
    }).trimEnd())
  }
}
for (const line of types.stdout.split(/\r?\n/)) {
  const code = line.match(/\berror TS(\d+):/)
  if (code && (symbols.has(Number(code[1])) || !line.includes('): error TS'))) diagnostics.push(line)
}
if (types.status !== 0 && !/error TS\d+/.test(types.stdout)) throw new Error('Vue checker did not emit diagnostics')
if (diagnostics.length) {
  for (const row of diagnostics) console.error(row)
  process.exitCode = 1
} else console.log(`Admin symbols OK: ${vue} Vue SFCs and ${script} JavaScript/TypeScript sources`)
