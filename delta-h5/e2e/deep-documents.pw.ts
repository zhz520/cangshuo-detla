import { test,fixtureApi } from './apiFixture'
import { expect } from '@playwright/test'
import {mkdir} from 'node:fs/promises'
import {join} from 'node:path'
for(const [name,key,label] of [['terms','user_agreement','服务协议'],['privacy','privacy_policy','隐私政策'],['about','about_us','关于我们']]){
  test('公开内容：可键盘阅读后台宽表，正文不撑开手机视口 · '+name,async({page})=>{
    await page.setViewportSize({width:320,height:700})
    const requests:string[]=[]
    await fixtureApi(page,r=>{
      const url=new URL(r.request().url())
      if(url.pathname.includes('/content/key/')){
        requests.push(url.pathname);expect(r.request().headers().authorization).toBeUndefined()
        return r.fulfill({json:{code:200,data:{configValue:'<h2>'+label+'</h2><p>页面内容来自当前站点。</p><table><thead><tr>'+Array.from({length:12},(_,i)=>'<th>项目'+(i+1)+'</th>').join('')+'</tr></thead><tbody><tr>'+Array.from({length:12},(_,i)=>'<td>条目'+(i+1)+'</td>').join('')+'</tr></tbody></table><p>请保留完整的内容。</p>'}}})
      }
      return r.fulfill({json:{code:200,data:[]}})
    })
    await page.goto('/legal/'+name)
    const area=page.getByRole('article'),copy=area.getByRole('region',{name:'表格 1'}), title=area.getByRole('heading',{name:label})
    await expect(area.getByRole('columnheader')).toHaveCount(12)
    expect(requests).toEqual(['/api/system/content/key/'+key])
    expect(await page.evaluate(()=>document.documentElement.scrollWidth)).toBe(320)
    const overflow=await copy.evaluate(el=>el.scrollWidth-el.clientWidth)
    expect(overflow).toBeGreaterThan(0)
    const x=(await title.boundingBox())!.x
    await expect.poll(async () => {
      await copy.press('ArrowRight')
      return copy.evaluate(el => el.scrollLeft)
    }).toBeGreaterThan(0)
    expect((await title.boundingBox())!.x).toBe(x)
    await expect(area.getByText('请保留完整的内容。')).toBeVisible()
    if(process.env.DELTA_VISUAL_DIR){
      const dir=join(process.env.DELTA_VISUAL_DIR,'documents');await mkdir(dir,{recursive:true})
      await page.screenshot({path:join(dir,name+'.png'),animations:'disabled'})
    }
  })
}

test('公开内容：空段和 NBSP 显示空态，正文保留安全标记和图片', async ({ page }) => {
  const values = {
    user_agreement: '<p><br></p><div><span>&nbsp;\u00a0&#160;&#xA0;</span></div>',
    privacy_policy: '<h2>站点隐私说明</h2><p class="custom">保留<strong>正文</strong>' +
      '<a href="data:text/plain,blocked" onclick="not-allowed">不安全链接</a></p><script type="application/json">{}</script>',
    about_us: '<p><img src="/legal-test.png" alt="站点图示" onerror="not-allowed"></p>',
  }
  await page.route('**/legal-test.png', r => r.fulfill({ status: 204 }))
  await fixtureApi(page, r => {
    const key = new URL(r.request().url()).pathname.split('/').at(-1) as keyof typeof values
    return r.fulfill({ json: { code: 200, data: { configValue: values[key] } } })
  })
  await page.goto('/legal/terms')
  await expect(page.getByText('暂无内容', { exact: true })).toBeVisible()
  const article = page.getByRole('article')
  await expect(article).toHaveCount(0)
  await page.goto('/legal/privacy')
  await expect(article.getByRole('heading', { name: '站点隐私说明' })).toBeVisible()
  await expect(article.locator('strong')).toHaveText('正文')
  await expect(article.getByText('不安全链接')).not.toHaveAttribute('href')
  await expect(article.locator('[onclick], script')).toHaveCount(0)
  await page.goto('/legal/about')
  await expect(article.getByRole('img', { name: '站点图示' })).toBeVisible()
  await expect(article.locator('[onerror]')).toHaveCount(0)
  await page.reload()
  await expect(article.getByRole('img', { name: '站点图示' })).toBeVisible()
})

test('登录、游客结算和设置的协议链接只读对应站点正文', async ({ page }) => {
  const keys: Record<string, string> = {
    user_agreement: '站点自定义用户协议', privacy_policy: '站点自定义隐私政策', about_us: '站点自定义关于内容',
  }
  const contentReads: string[] = []
  const writes: string[] = []
  await fixtureApi(page, r => {
    const path = new URL(r.request().url()).pathname
    if (path.startsWith('/api/system/content/key/')) {
      const key = path.split('/').at(-1)!
      contentReads.push(key)
      expect(r.request().method()).toBe('GET')
      expect(r.request().headers().authorization).toBeUndefined()
      return r.fulfill({ json: { code: 200, data: { configValue: '<p>' + keys[key] + '</p>' } } })
    }
    // Quote is a calculation-only endpoint; check that no login/order mutations occur.
    if (r.request().method() !== 'GET' && path !== '/api/order/quote') writes.push(path)
    const data: Record<string, object> = {
      '/api/system/config/site': { order_purchase_enabled: 'true', order_guest_checkout_enabled: 'true', wx_pay_enabled: 'true', wx_pay_official_enabled: 'true' },
      '/api/user/auth/login-policy': { primaryMethod: 'PHONE', phoneEnabled: true, available: true },
      '/api/product/23': { categoryId: 4 },
      '/api/order/quote': { productId: 23, amount: '28.75', productName: '示例训练预约' },
    }
    return r.fulfill({ json: { code: 200, data: data[path] ?? [] } })
  })
  const article = page.getByRole('article')
  const rows = [
    ['/login', '用户协议', 'user_agreement'],
    ['/login', '隐私政策', 'privacy_policy'],
    ['/checkout/23', '用户协议', 'user_agreement'],
    ['/checkout/23', '隐私政策', 'privacy_policy'],
    ['/account/services', '用户协议', 'user_agreement'],
    ['/account/services', '隐私政策', 'privacy_policy'],
    ['/account/services', '关于我们', 'about_us'],
  ] as const
  for (const [source, label, key] of rows) {
    await page.goto(source)
    if (source === '/checkout/23') await expect(page.getByText('应付金额 ¥28.75')).toBeVisible()
    await page.getByRole('link', { name: label, exact: true }).click()
    await expect(article).toHaveText(keys[key])
    await page.getByRole('button', { name: '返回', exact: true }).click()
    await expect(page).toHaveURL(new RegExp(source + '$'))
  }
  expect(contentReads).toEqual(rows.map(row => row[2]))
  expect(writes).toEqual([])
})
