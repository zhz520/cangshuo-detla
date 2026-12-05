// Read-only by default; explicit --write replaces only the generated Markdown files.
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import ts from 'typescript'
import { parse } from 'vue/compiler-sfc'
import { modules } from './ui-module-checks.mjs'

const root = fileURLToPath(new URL('../../', import.meta.url))
const app = 'delta-h5/', src = app + 'src/', router = src + 'app/routes.ts', shell = src + 'App.vue'
const read = file => readFileSync(path.join(root, file), 'utf8').replace(/\r\n/g, '\n')
const sharedViews = ['contracts/VerifiedPlayerBadge.vue','contracts/GridListToggle.vue']
const local = (caller, spec) => {
  assert(spec.startsWith('.'), caller + ': unsupported Vue import ' + spec)
  const file = path.posix.join(path.posix.dirname(caller), spec)
  assert((file.startsWith(src) || sharedViews.includes(file)) && existsSync(path.join(root, file)), caller + ': missing view ' + file)
  return file
}
const list = dir => readdirSync(path.join(root, dir), { withFileTypes:true }).flatMap(entry =>
  entry.isDirectory() ? list(dir + entry.name + '/') : [dir + entry.name]).sort()
function source(file, code = read(file)) {
  const tree = ts.createSourceFile(file, code, ts.ScriptTarget.Latest, true, ts.ScriptKind.TS)
  assert(!tree.parseDiagnostics.length, 'TypeScript parse failed: ' + file)
  return tree
}
function visit(node, fn) { fn(node); node.forEachChild(child => visit(child, fn)) }
function prop(obj, key) {
  assert(obj && ts.isObjectLiteralExpression(obj), 'Expected literal route object')
  return obj.properties.find(p => p.name && (p.name.text === key))?.initializer
}
function literal(node, where) {
  assert(node && ts.isStringLiteralLike(node), 'Expected static string: ' + where)
  return node.text
}

// Parse router records, not arbitrary import() strings elsewhere in the file.
const routeTree = source(router)
let array
let registered = false
visit(routeTree, n => {
  if (ts.isVariableDeclaration(n) && n.name.getText() === 'routes') array = n.initializer
  if (ts.isCallExpression(n) && n.expression.getText()==='createRouter') {
    const options=n.arguments[0]
    registered=ts.isObjectLiteralExpression(options) && options.properties.some(p=>
      p.name?.getText()==='routes' && (ts.isShorthandPropertyAssignment(p) || p.initializer?.getText()==='routes'))
  }
})
assert(registered, 'Review router: scanned routes array must be passed to createRouter')
assert(array && ts.isArrayLiteralExpression(array) && array.elements.length, 'Expected non-empty routes array')
const routes = array.elements.map(obj => {
  const url = literal(prop(obj, 'path'), 'path'), name = literal(prop(obj, 'name'), url)
  for (const key of ['children','redirect','alias','components']) assert(!prop(obj,key), name + ': support ' + key + ' before counting')
  assert(obj.properties.every(ts.isPropertyAssignment), name + ': unsupported computed/spread route')
  const fn = prop(obj,'component'), meta = prop(obj,'meta')
  let view
  if (fn?.getText()==='homeOutlet' && prop(obj,'beforeEnter')?.getText()==='enterHome') {
    // The synchronous outlet has no storefront markup. Follow the CSS-aware loader
    // to its actual SFC, rejecting ambiguous/missing roots instead of double-counting.
    const code = src + 'app/homeViewCode.ts', imports = []
    visit(source(code), n => {
      if (ts.isCallExpression(n) && n.expression.kind===ts.SyntaxKind.ImportKeyword)
        imports.push(literal(n.arguments[0], name))
    })
    assert.equal(imports.length, 1, name + ': expected exactly one real route view')
    view = local(code, imports[0])
  } else {
    assert(fn && ts.isArrowFunction(fn) && ts.isCallExpression(fn.body) && fn.body.expression.kind === ts.SyntaxKind.ImportKeyword,
      name + ': expected a lazy view import')
    view = local(router, literal(fn.body.arguments[0], name))
  }
  const group = view.startsWith(src + 'shared/') ? 'shared' : view.slice(src.length).split('/')[1]
  assert(Object.hasOwn(modules, group), view + ': add module risks and checks')
  return { url, name, view, group, title:literal(prop(meta,'title'), name), layout:prop(meta,'tab') ? '客户 Tab' : prop(meta,'playerTab') ? '打手 Tab¹' : '子页' }
})
for (const key of ['url','name']) assert.equal(new Set(routes.map(r=>r[key])).size, routes.length, 'Duplicate ' + key)

const files = [...list(src).filter(f=>f.endsWith('.vue')), ...sharedViews].sort(), edges = new Map(), actions = new Map(), shellScopes = new Map()
const framework = new Set(['RouterLink','RouterView','Transition','Teleport','KeepAlive','Suspense','TransitionGroup'])
const norm = s => s.replaceAll('-', '').toLowerCase()
for (const file of files) {
  const { descriptor:d, errors } = parse(read(file), {filename:file})
  assert(!errors.length && d.template?.ast && !d.template.src && !d.script?.src && !d.scriptSetup?.src, 'Unsupported SFC: ' + file)
  const imports = new Map(), used = new Set(), labels = new Set()
  for (const block of [d.script,d.scriptSetup].filter(Boolean)) {
    const script=source(file,block.content)
    for (const n of script.statements.filter(ts.isImportDeclaration)) {
      const spec = literal(n.moduleSpecifier, file)
      if (!spec.endsWith('.vue')) continue
      assert(n.importClause?.name, file + ': expected default SFC import')
      if(n.importClause.isTypeOnly)continue
      imports.set(norm(n.importClause.name.text), local(file,spec))
    }
    // Treat demand-loaded SFCs as component edges, not as untracked dynamic tags.
    visit(script,n=>{
      if(!ts.isVariableDeclaration(n)||!n.initializer||!ts.isCallExpression(n.initializer))return
      const factory=n.initializer.expression.getText()
      if(factory!=='lazyPanel'&&factory!=='defineAsyncComponent')return
      const loader=n.initializer.arguments[0]
      assert(loader&&ts.isArrowFunction(loader)&&ts.isCallExpression(loader.body)&&loader.body.expression.kind===ts.SyntaxKind.ImportKeyword,
        file+': expected '+factory+' literal import')
      const view=factory==='lazyPanel'?(ts.isObjectBindingPattern(n.name)&&n.name.elements.find(b=>(b.propertyName??b.name).getText()==='view')?.name):n.name
      assert(view&&ts.isIdentifier(view),file+': missing '+factory+' view binding')
      const spec=literal(loader.body.arguments[0],file)
      assert(spec.endsWith('.vue'),file+': expected demand-loaded SFC')
      imports.set(norm(view.text),local(file,spec))
    })
  }
  function template(node, routeScope='*') {
    if (node.type === 1) {
      const tag = node.tag, target = imports.get(norm(tag))
      // A conditional slot wrapper is a shell child but not necessarily rendered on every route.
      const condition=node.props.find(p=>p.type===7 && p.name==='if')?.exp?.content
      const named=file===shell && /^(?:currentRoute|route)\.name\s*===\s*['"]([^'"]+)['"]$/.exec(condition??'')
      if(named){assert(routes.some(r=>r.name===named[1]), 'Unknown shell route '+named[1]);routeScope=named[1]}
      if(file===shell && target){
        if(!shellScopes.has(target))shellScopes.set(target,new Set())
        shellScopes.get(target).add(routeScope)
      }
      if (target) used.add(target)
      else if (tag === 'component') {
        const expr = node.props.find(p=>p.arg?.content==='is')?.exp?.content
        // Router slot and native button/div choice are not local shared component imports.
        const bootSkeleton = file.endsWith('/PendingSkeleton.vue') && expr === "'delta-skeleton'" && read(app+'public/entry-skeleton.js').includes("customElements.define('delta-skeleton',")
        // UiIcon emits native SVG shapes compiled by scripts/icon-parts.ts, not Vue components.
        const iconPart = file===src+'shared/UiIcon.vue' && expr==='part.tag' && node.props.some(p=>
          p.type===7 && p.name==='for' && p.exp?.content==='(part,index) in drawing?.parts')
        assert(bootSkeleton || iconPart || (file===shell && expr==='Component') || /^.+\?\s*'button'\s*:\s*'div'$/.test(expr), file + ': resolve dynamic :is=' + expr)
      } else if (node.tagType===1) assert([...framework].some(x=>norm(x)===norm(tag)), file + ': unbound component ' + tag)
      if (['button','RouterLink','a','summary','legend','label'].includes(tag)) {
        const aria = node.props.find(p=>p.type===6 && p.name==='aria-label')?.value?.content
        const plain = node.children.filter(c=>c.type===2).map(c=>c.content.trim()).join('').trim()
        const label = aria || plain
        if (label && /[\p{L}\p{N}]/u.test(label)) labels.add(label.replace(/\s+/g,' '))
      }
    }
    for (const child of node.children ?? []) if (typeof child==='object') template(child,routeScope)
  }
  template(d.template.ast)
  edges.set(file, used); actions.set(file, [...labels])
}
const views = new Set(routes.map(r=>r.view)), parents = new Map(files.map(file=>[file,[]]))
for (const [parent, children] of edges) for (const child of children) parents.get(child).push(parent)
function closure(start, found = new Set()) {
  if (found.has(start)) return found
  assert(edges.has(start), 'Unscanned SFC ' + start)
  found.add(start)
  for (const child of edges.get(start)) closure(child, found)
  return found
}
const rootTree = closure(shell), impact = new Map(files.map(f=>[f,[]]))
for (const r of routes) for (const child of closure(r.view)) impact.get(child).push(r.name)
const shellImpact = new Map([[shell,new Set(['*'])]])
for(const [wrapper,scope] of shellScopes)for(const f of closure(wrapper)){
  if(!shellImpact.has(f))shellImpact.set(f,new Set())
  for(const name of scope)shellImpact.get(f).add(name)
}
for (const f of files) assert(rootTree.has(f) || impact.get(f).length, 'Unreachable component (router/template): ' + f)
const main = src + 'main.ts', entryTree = source(main)
const mountName = entryTree.statements.find(n=>ts.isImportDeclaration(n) && n.moduleSpecifier.text==='./App.vue')?.importClause?.name?.text
let mounted = false
visit(entryTree,n=>{
  if (ts.isCallExpression(n) && n.expression.getText()==='createApp' && n.arguments[0]?.getText()===mountName) mounted=true
})
assert(mountName && mounted, 'Review app mount')

const legacy = JSON.parse(read('contracts/h5-route-migration.json'))
assert.equal(new Set(legacy.map(x=>x.legacy)).size, legacy.length, 'Duplicate legacy route in migration contract')
const legacyKey = r=>r.url.replace(/:\w+\(\\d\+\)/g, ':id')
for (const row of legacy) assert(routes.some(r=>legacyKey(r)===row.target), 'Review legacy entry ' + row.legacy)
const staff = legacy.filter(x=>x.group==='staff')
const staffRouter = 'delta-admin-ui/src/router/index.js', h5Layout = 'delta-admin-ui/src/layout/H5Layout.vue'
assert(read(staffRouter).includes('buildH5Routes(pageRoutes, H5Layout)') && read(staffRouter).includes("'/h5/login'") &&
  existsSync(path.join(root,h5Layout)) && routes.some(r=>r.url==='/work/staff') && staff.length && staff.every(r=>r.target==='/work/staff'),
  'Recheck independent staff mobile boundary')

const probeFile = app + 'e2e/ui-subpages.pw.ts', probes = new Set()
visit(source(probeFile), n=>{
  if (ts.isCallExpression(n) && n.expression.getText()==='inspectView') {
    const name = literal(n.arguments[1], 'inspectView route')
    assert(routes.some(r=>r.name===name), 'Unknown visual route ' + name); probes.add(name)
  }
})
for (const group of Object.keys(modules)) assert(routes.some(r=>r.group===group && probes.has(r.name)), 'No visual checkpoint for ' + group)

const md = s=>String(s).replaceAll('|','\\|'), code = s=>'\x60'+md(s)+'\x60'
const link = (file, label=path.posix.basename(file))=>'['+md(label)+'](../../'+file+')'
const sfc = f=>link(f,path.posix.basename(f,'.vue'))
const join = xs=>xs.join('、') || '—'
const row = xs=>'| '+xs.join(' | ')+' |'
const table = (heads,rows)=>[row(heads),row(heads.map(()=> '---')),...rows.map(row),''].join('\n')
const marker = '<!-- GENERATED by delta-h5/scripts/ui-inventory.mjs; do not edit -->'
const instructions = '在 delta-h5 目录运行 '+code('node scripts/ui-inventory.mjs --check')+'（只读，过期返回非零）；有意变更后运行 '+code('node scripts/ui-inventory.mjs --write')+'，评审两份差异。'
const inventory = [
  marker,'# 用户端功能、路由与组件','',
  '分母：'+routes.length+' 条 Vue Router 注册记录（含兜底），'+views.size+' 个独立路由视图，'+(files.length-views.size-1)+' 个非路由组件，另有 1 个应用壳。'+legacy.length+' 个旧链接是入口映射，不另算新页面。','',
  '## 产品边界','',
  '- 客户、游客、打手以及工作人员跳转入口：'+link(router,'delta-h5 路由表')+'。共用视图不代表共用身份。¹ 打手底栏还要求打手已登录。',
  '- 工作人员移动后台实际在 '+link(staffRouter,'delta-admin-ui 路由表')+'：'+code('/h5/login')+' 与 '+code('/h5')+'，使用 '+link(h5Layout)+'；PC 与移动按入口区分。用户端 '+code('/work/staff')+' 只通过 '+link(src+'features/workforce/StaffEntryView.vue')+' 和 '+link(src+'features/workforce/api.ts','staffDestination')+' 跳已配置的独立 HTTPS 后台，不携带客户身份。本批不改后台或验收后台业务。',
  '- 原 `delta-mp` 目录已移除，'+link('contracts/h5-route-migration.json')+' 保留历史入口映射（工作人员入口 '+join(staff.map(x=>code(x.legacy)))+' 均跳至 `/work/staff`）；微信真机与生产环境需单独实测。','',
  '## 公共组件使用约定','',
  table(['组件或原语','接入与保护规则'],[
    ['App / RouterView / CatalogScreen','顶栏与两个角色的底栏由壳负责；沿用路由名、元数据、RouterLink 与导航历史。详情不要自行重建一套导航。'],
    ['ConfirmPrompt / RecoveryPanel','需确认的会话写操作必须由拥有者检查身份与当前目标；取消默认聚焦且不写入。维护与失效深链共用恢复布局，只有维护状态双清才回首页。'],
    ['AccessEntry','用在受限业务页面的登录/工作台入口；必须传原页面的 to 与对应身份文案，保留原守卫和键盘导航。这个组件不是鉴权或业务数据加载器。'],
    ['LoadFeedback','传 pending / error / empty；仅 retry 事件触发原请求。无内容才显示整块骨架，追加和后台刷新不盖住已有行。'],
    ['AvatarImage','头像缺失或加载失败时用本站站标，再回退包内默认头像；商品、封面和凭证不使用头像回退。'],
    ['MediaImage / GalleryPreview','MediaImage 接收 src、alt、eager；调用处先预留比例。GalleryPreview 接收 urls 和 label，open(index) 展示当前图，保留 Esc 和左右键。不要另造展示 URL 或把敏感媒体存入跨用户缓存。'],
    ['按钮 / Tabs / 过滤','操作用 button，跳转用 RouterLink / 安全链接。使用 .button、.primary 和真实 disabled、aria-pressed 或 aria-current；切换不能吞掉筛选条件。'],
    ['列表 / 卡片 / 表单','使用 .stack、.card、.control、.check 与原生输入；稳定 key 按业务 ID。不把卡中按钮变成整卡点击，不把表单验证移到视觉层。'],
    ['反馈 / 弹层','局部状态用 status，错误用 alert 或 LoadFeedback；复用现有反馈，不新建重复 Toast。原生 dialog 保留 showModal、关闭和焦点返回；动作表 data-presentation=sheet。'],
    ['媒体共享元素 / 分页','源图与目标图沿用现有媒体键；缺图、快速返回与减少动态时不阻塞导航。继续使用模块自有游标、追加和重试，不为播放动效重取全表。'],
  ]),
  '## 全路由','',
  '功能名称与底栏来自路由元数据；旧入口按 '+link('contracts/h5-route-migration.json')+' 归并。路径参数保留运行时约束。','',
  table(['模块','功能 / 路由名','注册路径','视图','布局','旧入口'],routes.map(r=>[r.group,r.title+' / '+code(r.name),code(r.url),sfc(r.view),r.layout,join(legacy.filter(x=>x.target===legacyKey(r)).map(x=>code(x.legacy)))])),
  '## 视图内功能线索','',
  '来自真实模板的静态按钮、标签、链接、表单名称（包含条件分支，动态文案不猜测）；不代表在所有身份下同时显示。另列直接使用的本地组件，嵌套调用见后表。','',
  table(['视图','直接组件','可识别的操作/表单'],[...views].sort().map(f=>[sfc(f),join([...edges.get(f)].sort().map(sfc)),join(actions.get(f).map(md))])),
  '## 公共与业务组件：谁在用','',
  '以 SFC 导入绑定与模板实际标签相交（包括别名、嵌套）；单纯 import 不算调用。路由影响列递归追到入口，表示可能渲染，不表示本次浏览器覆盖。Vue 内置组件与普通 HTML 元素不计入分母。','',
  table(['组件','直接调用者','可能影响的路由名'],files.filter(f=>!views.has(f)).map(f=>[
    sfc(f),f===shell?link(main):join(parents.get(f).map(sfc)),shellImpact.get(f)?.has('*')?'全局应用壳':join([...new Set([...(shellImpact.get(f)??[]),...impact.get(f)])].map(code))])),
  instructions,'',
].join('\n')

const checklist = [
  marker,'# 用户端 UI 回归清单','',
  '这是回归动作清单，不是通过记录。本批按路由签收的画面、导航与业务断言见 [页面审计](UI_PAGE_AUDIT.md)。全路由/调用者分母见 [组件清单](./UI_COMPONENTS.md)；路由可解析、真实组件渲染、像素效果及生产业务通过是不同结论。','',
  '## 按模块验收','',
  table(['模块 / 注册数','主要风险','具体回归动作','已有行为用例（源码）'],Object.entries(modules).map(([group,m])=>[
    m.label+' / '+routes.filter(r=>r.group===group).length,m.risk,m.verify,
    join(m.specs.map(s=>{const f=app+'e2e/'+s+'.pw.ts';assert(existsSync(path.join(root,f)), 'Missing regression suite '+f);return link(f,s)}))])),
  '## 全路由冷启动与子页视觉门禁','',
  '用 [all-route-visual.pw.ts](../../delta-h5/e2e/all-route-visual.pw.ts) 从路由表生成 320/375/390/414/440/1024px 冷入口矩阵；每条实际挂载视图须出现指定正文、空态或登录提示，且没有横向溢出、脚本异常、HTTP 错误或业务写入。游客被拦截只证明守卫界面，不代表已验证登录后的业务。以下交互和模块测试另外执行。','',
  '运行 '+link(probeFile)+'（由主线程的 Playwright 配置启动）。下表只列用例实际命名的视图检查点；在 320 / 390 CSS px 使用真实路由、真实组件和模拟 API。检查页面及主要操作不越界、操作可命中并产生预期状态；留存视口截图用于人审，不冒充逐像素基线。','',
  '每个检查点附 PNG 到测试结果；设置 '+code('DELTA_VISUAL_DIR')+' 可额外导出到 '+code('subpages/<宽度>/<路由名>.png')+'。使用测试运行器的 '+code('--output <证据目录>')+' 指定原始测试产物位置。','',
  table(['模块','320 / 390 均设检查点','其余注册路由（未设本套视觉检查点）'],Object.keys(modules).map(g=>[
    modules[g].label,...[true,false].map(flag=>join(routes.filter(r=>r.group===g && probes.has(r.name)===flag).map(r=>code(r.name))))])),
  '## 不由截图代替的验收','',
  '- [ ] 默认、暗色、拟态服从租户策略；重点核对字号、长标题、价格、状态对比度、底部安全区。头图、头像、商品与凭证媒体保留原彩色，不给图片或祖先统一套灰度。',
  '- [ ] 校验滚动与粘性面板、键盘焦点和 Esc、返回路径、空/错误/恢复、禁用/加载和重复点击；应以状态、文字与操作区分结果，而非仅用颜色。',
  '- [ ] 对未设视觉检查点的路由，按上表风险补角色/数据，再从深链接和正常导航复验。旧路由兼容另跑 '+link(app+'scripts/route-inventory.mjs')+' 与 '+link(app+'e2e/legacy-routes.pw.ts')+'；链接冒烟不等于业务验收。',
  '- [ ] 身份/资金/授权后端、微信 WebView、实际支付与到账、真实浏览器的外部跳转（刷新/返回/重试/超时）、独立工作人员后台须另验；不以 fixture、302 或历史测试数代替。','',
  instructions,'',
].join('\n')

const args = process.argv.slice(2)
async function getCrossReport(){
  const {crossSurface}=await import('./cross-surface-audit.mjs')
  const serverPaths=readdirSync(path.join(root,'delta-game'),{withFileTypes:true}).filter(m=>m.isDirectory()&&existsSync(path.join(root,'delta-game',m.name,'src/main/java'))).flatMap(m=>list('delta-game/'+m.name+'/src/main/java/'))
  const report=await crossSurface({routes,legacy,legacyKey,rootFiles:[...serverPaths,...list(src)],read,probes})
  return report
}
if(args.length===1 && args[0]==='--cross-audit'){console.log(JSON.stringify(await getCrossReport(),null,2));process.exit(0)}
const {businessReport}=await import('./ui-business-report.mjs')
const mapping=businessReport(await getCrossReport())
assert(args.length<=1 && (!args.length || ['--check','--write'].includes(args[0])), 'Usage: node scripts/ui-inventory.mjs [--check|--write|--cross-audit]')
const {pageAudit}=await import('./ui-page-audit.mjs')
const audit=pageAudit({routes,files,views,read,actions,edges,parents,legacy,modules})
for (const [file, content] of [['docs/ui/BUSINESS_MAPPING.md',mapping],['docs/ui/UI_COMPONENTS.md',inventory],['docs/ui/UI_REGRESSION_CHECKLIST.md',checklist],['docs/ui/UI_PAGE_AUDIT.md',audit]]) {
  const dest = path.join(root,file), existing = existsSync(dest) ? read(file) : null
  if (existing===content) continue
  if (args[0]==='--write') {
    assert(existing===null || existing.startsWith(marker), 'Not overwriting hand-authored '+file)
    mkdirSync(path.dirname(dest),{recursive:true}); writeFileSync(dest,content); console.log('Generated '+file)
  } else { console.error('Missing/stale: '+file+'; review sources then regenerate with --write'); process.exitCode=1 }
}
console.log(routes.length+' routes; '+views.size+' route views; '+files.length+' SFCs; '+legacy.length+' legacy entries; '+probes.size+' subpage checkpoints.')
