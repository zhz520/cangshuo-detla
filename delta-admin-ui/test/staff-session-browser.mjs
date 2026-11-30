// Production bundle only, all API responses intercepted on an ephemeral loopback origin.
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { origin, serveDist } from './admin-routes-browser-fixture.mjs'
import { fixtureResponse } from '../../deploy/qa/theme-route-fixtures.mjs'

const moduleId = process.env.QA_PLAYWRIGHT_MODULE || 'playwright'
const { chromium } = await import(path.isAbsolute(moduleId) ? pathToFileURL(moduleId).href : moduleId)
const stop = await serveDist(path.resolve(process.argv[2] || 'dist'))
let browser
try {
  browser = await chromium.launch({ executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE || undefined })
  for (const h5 of [false, true]) {
    const ctx = await browser.newContext({ viewport: h5 ? {width:390,height:844} : {width:1366,height:900}, serviceWorkers:'block' })
    try {
      const family = randomBytes(16).toString('hex')
      const hint = (n,t) => '.' + Buffer.from(JSON.stringify({uuid:family+'.'+n, renewAt:t})).toString('base64url')+'.'
      const original=hint(1,1), next=hint(2,Date.now()+3600000)
      let renewals=0, kicks=0, denied=false, freshList=false
      const prefix = h5 ? '/h5' : ''
      await ctx.addInitScript(({value, scope}) => {
        if(location.origin !== scope) return
        localStorage.setItem('delta_admin_token',value)
        localStorage.setItem('delta_admin_user',JSON.stringify({adminId:11,role:'admin',nickname:'本地验收'}))
      },{value:original,scope:origin})
      await ctx.routeWebSocket('**/*', socket => socket.close())
      await ctx.route('**/*', async route => {
        const req=route.request(), url=new URL(req.url())
        if(url.origin!==origin) return route.abort()
        if(!url.pathname.startsWith('/api/')) return route.continue()
        const p=url.pathname.slice(4)
        const ok=data=>route.fulfill({json:{code:200,data}})
        if (p==='/cs/auth/refresh') { renewals++; return ok({token:next}) }
        if (p==='/cs/permissions') return ok(['system.manage','*'])
        if (p==='/system/admin/list') {
          if(denied) return route.fulfill({status:401,json:{code:401}})
          freshList = req.headers().authorization === 'Bearer '+next
          return ok({records:[{id:42,username:'fixture',role:'CS',status:1,nickname:'值班客服'}],total:1})
        }
        if(p==='/system/admin/42/force-offline' && req.method()==='POST') {
          if(req.headers().authorization === 'Bearer '+next) kicks++
          return ok(null)
        }
        const fixture=fixtureResponse({pathname:p,method:req.method(),theme:'default',auth:'admin',scenario:'normal'})
        return fixture?.known ? route.fulfill({status:fixture.status,json:fixture.body}) : ok({})
      })
      const page=await ctx.newPage()
      page.setDefaultTimeout(18000)
      await page.goto(origin+prefix+'/system/admin')
      await page.getByRole('button',{name:'强制下线'}).click()
      assert.equal(kicks,0)
      await page.getByRole('button',{name:/^(确定|确认|Yes)$/}).last().click()
      await page.getByText('已撤销全部登录会话',{exact:true}).waitFor()
      assert.ok(freshList)
      assert.equal(renewals,1); assert.equal(kicks,1)
      denied=true
      await page.getByRole('button',{name:'查询'}).click()
      await page.waitForURL(u=>u.pathname===prefix+'/login')
      assert.equal(new URL(page.url()).searchParams.get('redirect'),prefix+'/system/admin')
      console.log(h5?'H5: passed':'PC: passed')
    } finally { await ctx.close() }
  }
} finally { await browser?.close(); await stop() }
