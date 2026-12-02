import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { normalizePath } from 'vite'
import { parse, NodeTypes, type ElementNode } from '@vue/compiler-dom'
import type { Plugin } from 'vite'

// Builder only: client, SSR and static consumers use the same authored artwork.
export function compileIconParts(source: string) {
  const children = (node: { children: readonly {type: NodeTypes}[] }) =>
    node.children.filter((child): child is ElementNode => child.type === NodeTypes.ELEMENT)
  const attrs = (node: ElementNode): Record<string,string> => Object.fromEntries(node.props.map(prop => {
    if (prop.type !== NodeTypes.ATTRIBUTE || !prop.value) throw new Error('Non-static icon attribute')
    return [prop.name, prop.value.content]
  }))
  const [root] = children(parse(source))
  return Object.fromEntries(children(root).map(symbol => {
    const { id, ...frame } = attrs(symbol)
    if (symbol.tag !== 'symbol' || !id) throw new Error('Expected a named icon symbol')
    const parts = children(symbol).flatMap((node, index) => {
      if (!['path', 'rect', 'circle'].includes(node.tag)) throw new Error('Unsupported icon shape: ' + node.tag)
      const shape = attrs(node)
      const part = shape.fill === 'currentColor' && node.tag === 'circle' ? 'dot' : index === 0 ? 'stroke' : 'detail'
      // An absolute moveto starts an independent line. Do not split relative
      // subpaths, or normalize coupon perforations (their dash units matter).
      const strokes = /^tab-(orders|messages)(-active)?$/.test(id) && node.tag === 'path' && shape.d.startsWith('M')
        ? shape.d.split(/(?=M)/).map(d => ({...shape, d})) : [shape]
      return strokes.map(stroke => ({
        tag: node.tag, attrs: {...stroke, 'data-part':part, ...(!shape['stroke-dasharray'] && {pathLength:'100'})},
      }))
    })
    return [id, {frame, parts}]
  }))
}

export function inlineStoreIcons(): Plugin {
  const name = 'virtual:delta/store-icon-parts'
  const moduleId = '\0' + name
  let file:string
  return {
    name: 'inline-store-icons',
    enforce: 'pre',
    configResolved(config) {
      // Resolve from the Vite project root, never a temporary bundled config
      // URL or the caller's cwd. No asset query is visible to the browser.
      file = normalizePath(resolve(config.root,'src/shared/store-icons.svg'))
    },
    resolveId(id) { if (id === name) return moduleId },
    load(id) {
      if (id !== moduleId) return
      this.addWatchFile(file)
      const source = readFileSync(file,'utf8')
      if (this.environment.mode === 'build' && !this.environment.config.build.ssr)
        this.emitFile({type:'asset',name:'store-icons.svg',source})
      return 'export default ' + JSON.stringify(compileIconParts(source))
    },
    handleHotUpdate(ctx) {
      if (normalizePath(ctx.file) !== file) return
      const parts = ctx.server.moduleGraph.getModuleById(moduleId)
      if (parts) return [...ctx.modules,parts]
    },
  }
}
