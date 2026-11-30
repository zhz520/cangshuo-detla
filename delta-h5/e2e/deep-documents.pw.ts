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
    await copy.focus();await page.keyboard.press('End');await page.keyboard.press('ArrowRight')
    await expect.poll(()=>copy.evaluate(el=>el.scrollLeft)).toBeGreaterThan(0)
    expect((await title.boundingBox())!.x).toBe(x)
    await expect(area.getByText('请保留完整的内容。')).toBeVisible()
    if(process.env.DELTA_VISUAL_DIR){
      const dir=join(process.env.DELTA_VISUAL_DIR,'documents');await mkdir(dir,{recursive:true})
      await page.screenshot({path:join(dir,name+'.png'),animations:'disabled'})
    }
  })
}
