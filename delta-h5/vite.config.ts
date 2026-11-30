import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import { bundledAvatars } from './scripts/bundled-avatars.ts'
import { readFileSync } from 'node:fs'
import { isEntryIcon } from './src/shared/entryIcons.ts'
import { fileURLToPath } from 'node:url'

export default defineConfig(({ mode }) => {
  const { DELTA_DEV_API } = loadEnv(mode, process.cwd(), '')
  const proxy = DELTA_DEV_API
    ? { '/api': { target: DELTA_DEV_API, rewrite: (path: string) => path.replace(/^\/api(?=\/|$)/, ''), changeOrigin: false }, '/ws/chat': { target: DELTA_DEV_API, ws: true, changeOrigin: false } }
    : undefined
  return {
    define: { __VUE_PROD_DEVTOOLS__: false },
    plugins: [vue(), bundledAvatars(), {
      name: 'entry-icon-definitions',
      transformIndexHtml(html) {
        const sprite = readFileSync(new URL('./src/shared/store-icons.svg', import.meta.url), 'utf8')
        const symbols = [...sprite.matchAll(/<symbol id="([^"]+)"[^>]*>[\s\S]*?<\/symbol>/g)]
          .filter(([,id]) => id && isEntryIcon(id)).map(([symbol]) => symbol)
        if (!symbols.length || !html.includes('<!-- entry-icon-definitions -->')) throw new Error('Missing entry icon library')
        return html.replace('<!-- entry-icon-definitions -->',
          '<svg width="0" height="0" aria-hidden="true" focusable="false" style="position:absolute;pointer-events:none"><defs>' +
          symbols.join('') + '</defs></svg>')
      },
    }, {
      name:'home-entry-hint',apply:'build',
      transformIndexHtml:{order:'post',handler(html,ctx){
        const early=Object.values(ctx.bundle??{}).find(asset=>asset.type==='chunk'&&asset.facadeModuleId?.replaceAll('\\','/').endsWith('/app/earlyPolicy.ts'))
        if(!early||!/^assets\/[\w.-]+\.js$/.test(early.fileName)||!html.includes('<!-- public-policy-entry -->'))throw new Error('Cannot locate public policy entry')
        const policyClosure=new Set<string>()
        const checkPolicy=(file:string)=>{
          if(policyClosure.has(file))return
          policyClosure.add(file)
          const part=ctx.bundle?.[file]
          if(part?.type!=='chunk')return
          if(part.moduleIds.some(id=>/\/node_modules\/(?:@vue|vue(?:-router)?|pinia)\//.test(id.replaceAll('\\','/'))))
            throw new Error('Public policy entry depends on the application runtime')
          part.imports.forEach(checkPolicy)
        }
        checkPolicy(early.fileName)
        html=html.replace('<!-- public-policy-entry -->','<script type="module" async crossorigin src="/'+early.fileName+'"></script>')
        const home=Object.values(ctx.bundle??{}).find(a=>a.type==='chunk'&&a.facadeModuleId?.replaceAll('\\','/').endsWith('/features/catalog/HomeView.vue'))
        if(!home||!/^assets\/[\w.-]+\.js$/.test(home.fileName))throw new Error('Cannot locate the emitted public homepage module')
        if(!html.includes('data-home-module=""'))throw new Error('Missing early homepage hint target')
        // Only static dependencies of this specific view. Other routes, dialogs and
        // APIs stay lazy. Vite's emitted entry hints already cover the shell/runtime.
        const seen=new Set<string>(),hints:string[]=[]
        const visit=(name:string)=>{
          if(seen.has(name))return
          seen.add(name)
          if(!/^assets\/[\w.-]+\.(?:js|css)$/.test(name))return
          if(name!==home.fileName && !html.includes('"/'+name+'"'))hints.push('/'+name)
          const chunk=ctx.bundle?.[name]
          if(chunk?.type==='chunk'){
            for(const dep of chunk.imports)visit(dep)
            for(const css of chunk.viteMetadata?.importedCss??[])visit(css)
          }
        }
        visit(home.fileName)
        // Loading the view package early must NEVER evaluate main / install the app.
        const app = Object.values(ctx.bundle??{}).find(c=>c.type==='chunk'&&c.isEntry&&c.name==='index')
        if (!app || seen.has(app.fileName)) throw new Error('Home view depends on application boot')
        return html.replace('data-home-module=""','data-home-module="/'+home.fileName+'" data-home-deps="'+hints.join(' ')+'"')
      }}
    }, {
      // Router and Pinia need the real devtools API in the builder, never in a served chunk.
      name: 'no-production-vue-devtools', apply: 'build',
      generateBundle(_, bundle) {
        for (const chunk of Object.values(bundle)) {
          if (chunk.type !== 'chunk') continue
          const ids = [...chunk.moduleIds, ...chunk.imports, ...chunk.dynamicImports]
          if (ids.some(id => /(?:^|\/)@vue\/devtools(?:[-/]|$)/.test(id.replaceAll('\\', '/'))))
            this.error('Vue devtools in production chunk: ' + chunk.fileName)
        }
      },
    }],
    server: { host: '127.0.0.1', proxy },
    build: { target: ['chrome109', 'safari16.4'],rolldownOptions:{output:{codeSplitting:{groups:[{
      name:'entry-network', includeDependenciesRecursively:false,
      test: id=>/\/src\/(?:integrations\/http|features\/catalog\/(?:productRead|sku)|app\/(?:entryPolicy|earlyPolicy|homeWindow|detailEntry))\.ts$/.test(id.replaceAll('\\','/')),
    },{
      // Thumbnail, price and card primitives travel together across home,
      // category and search. Don't fold the HomeView or account pages into them.
      name:'catalog-media', includeDependenciesRecursively:false,
      test: id=>/\/src\/(?:shared\/(?:media\.ts|displayPrice\.ts|MediaImage\.vue)|features\/catalog\/ProductCards\.vue)(?:\?|$)/.test(id.replaceAll('\\','/')),
    },{
      // All five are already needed by home. Share a single request for these
      // small storefront utilities instead of discovering a chain of tiny files.
      name:'storefront-tools', includeDependenciesRecursively:false,
      test: id=>/\/src\/features\/(?:chat\/(?:CustomerServiceButton\.vue|api\.ts)|order\/checkout\.ts|catalog\/(?:api|searchHistory)\.ts)(?:\?|$)/.test(id.replaceAll('\\','/')),
    }]}},input:{
      // First-class view entry: common imports go to shared modules, not back
      // through the side-effectful main application. All routes share one Vue.
      HomeView:fileURLToPath(new URL('./src/features/catalog/HomeView.vue',import.meta.url)),
      index:fileURLToPath(new URL('./index.html',import.meta.url)),earlyPolicy:fileURLToPath(new URL('./src/app/earlyPolicy.ts',import.meta.url)),
    }} },
  }
})
