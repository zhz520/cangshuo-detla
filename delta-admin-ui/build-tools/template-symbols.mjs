import { compileScript, compileTemplate, parse } from 'vue/compiler-sfc'
import ts from 'typescript'
import { elementOnDemand } from './element-on-demand.mjs'

const builtins = new Set(['$attrs', '$data', '$el', '$emit', '$forceUpdate', '$nextTick', '$options', '$parent',
  '$props', '$refs', '$root', '$slots', '$watch', '$route', '$router'])
const globals = new Set(['RouterLink', 'RouterView', 'router-link', 'router-view'])

export function templateSymbols(source, filename) {
  // Analyze exactly the pre-transformed SFC that Vite hands to Vue.
  const checked = elementOnDemand().transform(source, filename)?.code ?? source
  const { descriptor, errors } = parse(checked, { filename })
  if (errors.length) return errors.map(error => String(error.message ?? error))
  if (!descriptor.template) return []
  if (descriptor.template.lang || descriptor.template.src) return ['unsupported external/non-HTML template']
  const bindings = (descriptor.script || descriptor.scriptSetup)
    ? compileScript(descriptor, { id: filename }).bindings : {}
  const template = compileTemplate({
    filename, id: filename, source: descriptor.template.content,
    compilerOptions: { bindingMetadata: bindings }
  })
  const issues = new Set(template.errors.map(error => String(error.message ?? error)))
  const render = ts.createSourceFile('render.js', template.code, ts.ScriptTarget.ESNext, true, ts.ScriptKind.JS)
  function visit(node) {
    if (ts.isPropertyAccessExpression(node) && node.expression.getText(render) === '_ctx') {
      const name = node.name.text
      if (!Object.hasOwn(bindings, name) && !builtins.has(name)) issues.add(`undefined template symbol: ${name}`)
    }
    if (ts.isCallExpression(node) && ts.isIdentifier(node.expression) &&
        ['_resolveComponent', '_resolveDirective'].includes(node.expression.text)) {
      const [name, self] = node.arguments
      if (name && ts.isStringLiteral(name) && self?.kind !== ts.SyntaxKind.TrueKeyword &&
          !globals.has(name.text) && !Object.hasOwn(bindings, name.text)) {
        issues.add(`unregistered ${node.expression.text === '_resolveComponent' ? 'component' : 'directive'}: ${name.text}`)
      }
    }
    ts.forEachChild(node, visit)
  }
  visit(render)
  return [...issues]
}
