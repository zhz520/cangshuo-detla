import assert from 'node:assert/strict'
import { access, readdir, readFile } from 'node:fs/promises'
import path from 'node:path'
import test from 'node:test'
import { fileURLToPath } from 'node:url'
import { compileScript, compileTemplate, parse } from 'vue/compiler-sfc'
import { elementOnDemand } from '../build-tools/element-on-demand.mjs'
import { navigationIcon } from '../src/utils/navigation-icons.js'

const root = fileURLToPath(new URL('../src/', import.meta.url))
async function* sources(dir) {
  for (const item of await readdir(dir, { withFileTypes: true })) {
    const file = path.join(dir, item.name)
    if (item.isDirectory()) yield* sources(file)
    else if (item.name.endsWith('.vue')) yield file
  }
}

test('production templates bind their own Element components, styles and directives', async () => {
  const plugin = elementOnDemand()
  for await (const filename of sources(root)) {
    const source = await readFile(filename, 'utf8')
    const transformed = plugin.transform(source, filename)?.code || source
    for (const [, css] of transformed.matchAll(/import '(element-plus\/es\/components\/[^']+\/style\/css)'/g))
      await access(fileURLToPath(import.meta.resolve(css)))
    const { descriptor, errors } = parse(transformed, { filename })
    assert.deepEqual(errors, [], filename)
    if (!descriptor.template) continue
    const bindings = descriptor.script || descriptor.scriptSetup ? compileScript(descriptor, { id: 'qa' }).bindings : {}
    const template = compileTemplate({ filename, id: 'qa', source: descriptor.template.content,
      compilerOptions: { bindingMetadata: bindings } })
    assert.deepEqual(template.errors, [], filename)
    // Only the router is globally installed. A missed tag can otherwise render
    // as an unknown HTML element without a warning in a production build.
    for (const [, tag] of template.code.matchAll(/_resolveComponent\("([^"]+)"\)/g))
      assert.ok(['router-view', 'router-link', 'RouterView', 'RouterLink'].includes(tag), filename + ': ' + tag)
    assert.doesNotMatch(template.code, /_resolveDirective\("loading"\)/, filename)
  }
})

test('all serialized navigation icon names resolve to their designated SVG component', async () => {
  const [routes, nav, mobile] = await Promise.all(['router/index.js', 'utils/navigation.js', 'utils/mobile-navigation.js']
    .map(file => readFile(path.join(root, file), 'utf8')))
  const icons = new Set([...Array.from((routes + nav).matchAll(/\bicon\s*:\s*'([A-Z]\w*)'/g), m => m[1]),
    ...Array.from(mobile.matchAll(/'\/[^']*'\s*:\s*'([A-Z]\w*)'/g), m => m[1])])
  assert.ok(icons.size > 0)
  for (const name of icons) assert.equal(navigationIcon(name)?.name, name)
})
