import { parse, MagicString } from 'vue/compiler-sfc'

// Bind the actual template tags in their owning SFC. Keeping these imports in
// <script setup> lets the Vue compiler and Rollup preserve route boundaries.
// Use the lockfile's own SFC compiler; no generated registry or runtime scanner.
export function elementOnDemand() {
  return {
    name: 'delta:element-template-imports',
    enforce: 'pre',
    transform(source, id) {
      if (!id.endsWith('.vue') || id.includes('/node_modules/')) return
      const { descriptor, errors } = parse(source, { filename: id })
      if (errors.length || !descriptor.template?.ast) return // let plugin-vue report source diagnostics
      const components = new Map()
      let loading = false
      function visit(node) {
        if (node.tag) {
          const tag = node.tag.replace(/([a-z0-9])([A-Z])/g, '$1-$2').toLowerCase()
          if (tag.startsWith('el-')) components.set(tag.slice(3), tag.replace(/(?:^|-)(\w)/g, (_, c) => c.toUpperCase()))
          if (node.props?.some(p => p.rawName?.split('.')[0] === 'v-loading')) loading = true
        }
        for (const child of node.children || []) if (typeof child === 'object') visit(child)
      }
      visit(descriptor.template.ast)
      if (!components.size && !loading) return
      const imports = []
      if (components.size) imports.push(`import { ${[...components.values()].join(', ')} } from 'element-plus'`)
      if (loading) imports.push("import { vLoading } from 'element-plus'")
      for (const name of [...components.keys(), ...(loading ? ['loading'] : [])]) {
        imports.push(`import 'element-plus/es/components/${name}/style/css'`)
      }
      const result = new MagicString(source)
      const code = '\n' + imports.join('\n') + '\n'
      if (descriptor.scriptSetup) result.appendLeft(descriptor.scriptSetup.loc.start.offset, code)
      else result.append('\n<script setup>' + code + '</script>\n')
      return { code: result.toString(), map: result.generateMap({ hires: true, source: id }) }
    }
  }
}
