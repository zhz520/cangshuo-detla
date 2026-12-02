import { readFile, writeFile, mkdir } from 'node:fs/promises'
import { createHash } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { createRequire } from 'node:module'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

export const repoRoot = path.resolve(fileURLToPath(new URL('../../', import.meta.url)))
export const inventoryRelativePath = 'theme-route-inventory.json'
export const profiles = [
  { id: 'customer-mobile', app: 'customer', viewport: { width: 390, height: 844 }, mobile: true },
  { id: 'customer-small', app: 'customer', viewport: { width: 320, height: 568 }, mobile: true },
  { id: 'admin-pc-wide', app: 'admin', variant: 'pc', viewport: { width: 1440, height: 900 } },
  { id: 'admin-pc-narrow', app: 'admin', variant: 'pc', viewport: { width: 390, height: 844 } },
  { id: 'admin-h5-mobile', app: 'admin', variant: 'h5', viewport: { width: 390, height: 844 }, mobile: true },
  { id: 'admin-h5-wide', app: 'admin', variant: 'h5', viewport: { width: 1440, height: 900 } },
]

export function dDrivePath(value) {
  if (!value?.trim()) throw new Error('Specify an output or QA_TEMP path on D:')
  const absolute = path.resolve(value)
  if (!/^D:[\\/]/i.test(absolute)) throw new Error('Output must be on D:')
  return absolute
}
export function localOrigin(value) {
  const url = new URL(value)
  if (url.protocol !== 'http:' || !['127.0.0.1', 'localhost', '[::1]'].includes(url.hostname) || url.username || url.password || url.pathname !== '/' || url.search || url.hash) {
    throw new Error('Only a plain loopback HTTP origin is allowed')
  }
  return url.origin
}
export function gitSnapshot() {
  const run = args => execFileSync('git', args, { cwd: repoRoot, encoding: 'utf8' }).trim()
  // Paths/status only; never read .env, credentials, user profiles, or untracked file contents.
  return { branch: run(['branch', '--show-current']), head: run(['rev-parse', 'HEAD']), status: run(['status', '--short']).split(/\r?\n/).filter(Boolean) }
}
export async function hashSources() {
  const files = ['delta-h5/src/app/routes.ts', 'delta-admin-ui/src/router/index.js', 'delta-admin-ui/src/utils/h5-route.js',
    'docs/VIBE_CODING.md', 'docs/CURRENT_STATE.md', 'docs/ARCHITECTURE.md', 'docs/BUSINESS_RULES.md',
    'docs/CONFIGURATION.md', 'docs/ai/CONTEXT.md']
  return Object.fromEntries(await Promise.all(files.map(async file => [file, createHash('sha256').update(await readFile(path.join(repoRoot, file))).digest('hex')])))
}

// Interpret only static route declarations. No eval, router import, component execution, or guard replacement.
function literal(node, routeBindings) {
  if (!node) return undefined
  if (['StringLiteral', 'NumericLiteral', 'BooleanLiteral'].includes(node.type)) return node.value
  if (node.type === 'NullLiteral') return null
  if (node.type === 'ArrayExpression') return node.elements.map(el => literal(el, routeBindings))
  if (node.type === 'ObjectExpression') return Object.fromEntries(node.properties.map(prop => {
    if (prop.type !== 'ObjectProperty' || prop.computed) throw new Error('Unsupported dynamic route property')
    const key = prop.key.name ?? prop.key.value
    const binding = prop.value.type === 'Identifier' && routeBindings?.get(key + ':' + prop.value.name)
    return [key, binding || literal(prop.value, routeBindings)]
  }))
  if (node.type === 'Identifier' && ['Layout', 'H5Layout'].includes(node.name)) return `@/layout/${node.name === 'Layout' ? 'index' : 'H5Layout'}.vue`
  if (node.type === 'ArrowFunctionExpression' && node.body.type === 'CallExpression' && node.body.callee.type === 'Import') return literal(node.body.arguments[0])
  if (node.type === 'ArrowFunctionExpression') return '[dynamic-function]'
  throw new Error(`Unsupported route expression: ${node.type}; update inventory parser explicitly`)
}
function walk(node, visit) {
  if (!node || typeof node !== 'object') return
  if (node.type) visit(node)
  for (const value of Object.values(node)) {
    if (Array.isArray(value)) value.forEach(item => walk(item, visit))
    else if (value && typeof value === 'object') walk(value, visit)
  }
}
const joinRoute = (parent, child) => child.startsWith('/') ? child : `${parent.replace(/\/$/, '')}/${child}`.replace(/\/$/, '') || '/'
function flatten(routes, variant, parent = '', inherited = {}, ancestors = []) {
  return routes.flatMap(route => {
    const routePath = joinRoute(parent, route.path)
    const meta = { ...inherited, ...route.meta }
    const roleRequirements = [...ancestors, ...(route.meta?.roles ? [route.meta.roles] : [])]
    if (route.children?.length) return flatten(route.children, variant, routePath, meta, roleRequirements)
    if (route.redirect) return []
    if (!route.component) throw new Error(`Unrenderable leaf requires explicit treatment: ${routePath}`)
    const catchAll = routePath.includes(':pathMatch')
    return [{ id: `${variant}:${routePath}`, app: 'admin', variant, path: routePath,
      samplePath: catchAll ? routePath.replace(':pathMatch(.*)*', '__qa_missing_route__') : routePath.replace(/:id\b/g, '900001'),
      title: meta.title || route.name || routePath, component: route.component, name: route.name || null, meta, roleRequirements,
      fixtureAuth: routePath.endsWith('/login') ? 'anonymous' : 'admin',
      purpose: catchAll ? 'intentional-404' : routePath.endsWith('/403') ? 'intentional-403' : 'function-page' }]
  })
}
// Keep navigation-only entries separate: they have no independently rendered view.
function redirectInventory(routes, variant, parent = '') {
  return routes.flatMap(route => {
    const p = joinRoute(parent, route.path)
    return [...(route.redirect ? [{ path: p, variant, target: route.redirect }] : []),
      ...redirectInventory(route.children || [], variant, p)]
  })
}
const customerQuery = {
  'pages/players/detail': { id: '900001' },
  'pages/product/detail': { id: '900001' },
  'pages/order/create': { productId: '900001', productName: '合成测试服务' },
  'pages/order/detail': { id: '900001' },
  'pages/order/pay': { orderId: '900002', amount: '88.00' },
  'pages/review/create': { orderId: '900001' },
  'pages/complaint/create': { orderId: '900001' },
  'pages/complaint/detail': { id: '900001' },
  'pages/chat/room': { sessionId: '900001', name: '合成测试会话' },
  'pages-player/order/detail': { id: '900001' },
  'pages-player/order/progress': { orderId: '900001' },
  'pages-player/invite/teammate': { orderId: '900001' },
  'pages-player/invite/list': { orderId: '900001' },
  'pages-player/chat/room': { sessionId: '900001', name: '合成测试会话' },
  'pages-player/withdraw/detail': { id: '900001' },
  'pages-player/account/edit': { id: '900001' },
}
export async function buildInventory() {
  const require = createRequire(path.join(repoRoot, 'delta-admin-ui/package.json'))
  const { parse } = require('@babel/parser')
  const h5Source = await readFile(path.join(repoRoot, 'delta-h5/src/app/routes.ts'), 'utf8')
  const h5Ast = parse(h5Source, { sourceType: 'module', plugins: ['typescript'] })
  let customerNode
  walk(h5Ast, node => {
    if (node.type === 'VariableDeclarator' && node.id.name === 'routes' && node.init?.type === 'ArrayExpression') customerNode = node.init
  })
  if (!customerNode) throw new Error('delta-h5 routes declaration changed: inspect delta-h5/src/app/routes.ts')
  // The cold-home outlet is a registered Vue component, not a second route.
  // Resolve only its two named imports in their declared record fields. Other
  // identifiers and computed expressions must still fail closed.
  const bindings = new Map()
  for (const stmt of h5Ast.program.body) {
    if (stmt.type !== 'ImportDeclaration' || stmt.source.value !== './homeOutlet') continue
    for (const spec of stmt.specifiers) {
      if (spec.type !== 'ImportSpecifier') continue
      const field = {homeOutlet:'component', enterHome:'beforeEnter'}[spec.imported.name]
      if (field) bindings.set(field + ':' + spec.local.name, 'delta-h5/src/app/homeOutlet.ts#' + spec.imported.name)
    }
  }
  const customer = literal(customerNode, bindings).filter(r => r && !r.path.includes(':pathMatch')).map(r => {
    const clean = r.path.replace(/\([^)]*\)/g, '')
    const group = clean.startsWith('/work/') ? 'work' : clean.startsWith('/account') ? 'account' : 'customer'
    const sample = clean.replace(/:id\b/g, '900001')
    return {
      id: `customer:${r.path}`, app: 'customer', path: r.path, group, title: r.meta?.title || r.name || r.path,
      samplePath: sample, query: {},
      fixtureAuth: r.path === '/work/player/apply' ? 'user' : r.path.startsWith('/work/player') ? 'player' : (r.path.startsWith('/login') || r.path === '/work/staff') ? 'anonymous' : 'user',
      purpose: r.path === '/work/staff' ? 'staff-transfer-unconfigured-fixture' : 'function-page',
      component: String(r.component || '').replace(/^\.\.\//, 'delta-h5/src/')
    }
  })
  const routerSource = await readFile(path.join(repoRoot, 'delta-admin-ui/src/router/index.js'), 'utf8')
  const ast = parse(routerSource, { sourceType: 'module' })
  let desktopNode
  const extraH5 = []
  walk(ast, node => {
    if (node.type === 'VariableDeclarator' && node.id.name === 'desktopRoutes') desktopNode = node.init
    // The root's explicit mobile-only children do not have PC counterparts.
    if (['CallExpression', 'OptionalCallExpression'].includes(node.type) && node.callee?.property?.name === 'push'
      && node.callee.object?.object?.name === 'h5Root' && node.callee.object.property?.name === 'children') {
      extraH5.push(...node.arguments.map(route => literal(route)))
    }
    if (node.type === 'ObjectExpression') {
      const key = name => node.properties.find(p => (p.key?.name || p.key?.value) === name)?.value?.value
      if (key('path') === '/h5/login') extraH5.push(literal(node))
    }
  })
  if (!desktopNode || !['H5Login', 'H5Forbidden', 'H5NotFound'].every(name => extraH5.some(r => r.name === name))) throw new Error('Router structure changed: inspect explicit H5 declarations')
  const desktop = literal(desktopNode)
  const h5Module = await import(pathToFileURL(path.join(repoRoot, 'delta-admin-ui/src/utils/h5-route.js')).href)
  const h5 = h5Module.buildH5Routes(desktop, '@/layout/H5Layout.vue')
  const root = h5.find(route => route.path === '/h5')
  if (!root) throw new Error('Missing actual H5 root')
  root.children.push(...extraH5.filter(route => route.path !== '/h5/login'))
  h5.push(...extraH5.filter(route => route.path === '/h5/login'))
  const admin = [...flatten(desktop, 'pc'), ...flatten(h5, 'h5')]
  if (new Set(customer.map(route => route.path)).size !== customer.length || new Set(admin.map(route => route.id)).size !== admin.length) throw new Error('Duplicate registered routes')
  return { schemaVersion: 1, generatedAt: new Date().toISOString(), classification: 'SYNTHETIC ISOLATED LOCAL VISUAL AUDIT — NOT BUSINESS ACCEPTANCE',
    worktree: repoRoot, git: gitSnapshot(), sourceHashes: await hashSources(),
    derivation: { customer: 'delta-h5/src/app/routes.ts client routes', admin: 'Static AST of desktopRoutes; actual buildH5Routes helper; explicit H5 login and root children; inherited metadata and role requirements retained' },
    counts: { customerRegistered: customer.length, customerMain: customer.filter(r => r.group === 'pages').length, player: customer.filter(r => r.group === 'pages-player').length, staffTransfer: customer.filter(r => r.group === 'pages-cs').length,
      adminPcLeaves: admin.filter(r => r.variant === 'pc').length, adminH5Leaves: admin.filter(r => r.variant === 'h5').length,
      adminPcFunctionPages: admin.filter(r => r.variant === 'pc' && r.purpose === 'function-page').length },
    themes: ['default', 'neumorphism', 'dark'], staffH5Themes: ['light', 'dark', 'frost'], profiles, routes: { customer, admin },
    redirects: [...redirectInventory(desktop, 'pc'), ...redirectInventory(h5, 'h5')],
    limitations: ['Inventory presence never constitutes rendering or business acceptance.', 'Fixtures use generated identities and records; list-empty states and seeded details are explicitly recorded per request.', 'No real login, payment, SMS, upload, settlement, authorization, upgrade, or production operation is exercised.', 'Closed dialogs, every status/data combination, actual iOS/Android/WeChat/QQ, mini-program builds, and subjective visual acceptance need separate validation.', 'Staff transfer fixture leaves staff_web_url empty; staff business pages are audited through the separate admin router.'] }
}
function inventoryOutput(file) {
  return dDrivePath(file || path.join(dDrivePath(process.env.QA_OUTPUT), inventoryRelativePath))
}
export async function writeInventory(file) {
  const inventory = await buildInventory()
  const output = inventoryOutput(file)
  await mkdir(path.dirname(output), { recursive: true })
  await writeFile(output, JSON.stringify(inventory, null, 2) + '\n')
  return inventory
}
if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const output = inventoryOutput(process.argv[2])
  const inventory = await writeInventory(output)
  console.log(JSON.stringify({ output, counts: inventory.counts }, null, 2))
}
