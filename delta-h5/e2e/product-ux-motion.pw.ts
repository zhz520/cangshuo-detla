import {homeBootstrap} from './fixtures/homeBootstrap'
import {expect,type Page,type TestInfo} from '@playwright/test'
import {writeFile} from 'node:fs/promises'
import {test,fixtureApi} from './apiFixture'

const image='/static/images/delta-default-avatar.png'
async function shop(page:Page){
  const item={id:16,name:'演练服务',price:9.9,coverImage:image,description:'<p>滚动须知</p>'.repeat(60)}
  await fixtureApi(page,r=>{
    const p=new URL(r.request().url()).pathname
    expect(r.request().method(),p).toBe('GET')
    const site={order_purchase_enabled:'true',player_directory_enabled:'true'}
    const data=p==='/api/public/bootstrap'?homeBootstrap({site,products:[item]}):p.endsWith('/config/site')?site:
      p==='/api/app/product/16'?{product:item}:
      p.endsWith('/product/list')?{records:[item],pages:1}: []
    return r.fulfill({json:{code:200,data}})
  })
}
async function shot(page:Page,info:TestInfo,name:string){
  const path=info.outputPath(name+'.png')
  await page.screenshot({path,scale:'css'});await info.attach(name,{path,contentType:'image/png'})
}
async function evidence(info:TestInfo,name:string,rows:unknown){
  const path=info.outputPath(name+'.json')
  await writeFile(path,JSON.stringify(rows,null,2));await info.attach(name,{path,contentType:'application/json'})
}
test('底栏：黑白实心选中，无背景块；连续帧保持位置与切换方向',async({page},info)=>{
  await shop(page);await page.goto('/catalog')
  const bar=page.getByRole('navigation',{name:'主导航'})
  await expect(bar.getByRole('link')).toHaveCount(5)
  const current=bar.getByRole('link',{name:'分类',exact:true})
  await expect(current).toHaveAttribute('aria-current','page')
  await shot(page,info,'catalog-tab')
  const samples=await bar.evaluate(async nav=>{
    const sample=()=>{
      const screen=document.querySelector<HTMLElement>('#content>.navigation-screen'),style=screen&&getComputedStyle(screen)
      return {time:performance.now(),route:location.pathname,id:nav===document.querySelector('.tabbar'),
        icons:[...nav.querySelectorAll('a svg')].map(svg=>svg.getBoundingClientRect().y),
        screens:document.querySelectorAll('#content>.screen').length,dir:screen?.dataset.motion,
        dx:style?.transform&&style.transform!=='none'?new DOMMatrix(style.transform).m41:0,
        active:nav.querySelector('[aria-current="page"]')?.getAttribute('href')}
    }
    const frames=[sample()]
    for(const path of ['/messages','/catalog']){
      nav.querySelector<HTMLAnchorElement>('a[href="'+path+'"]')!.click()
      const start=performance.now()
      do{await new Promise(requestAnimationFrame);frames.push(sample())}while((location.pathname!==path||performance.now()-start<360)&&performance.now()-start<4000)
    }
    return frames
  })
  await evidence(info,'tabs-raf',samples)
  expect(samples.every(r=>r.id&&r.screens===1&&r.icons.every((y,i)=>Math.abs(y-samples[0].icons[i])<1))).toBe(true)
  expect(samples.some(r=>r.route==='/messages'&&r.dir==='next'&&r.dx>0)).toBe(true)
  expect(samples.some(r=>r.route==='/catalog'&&r.dir==='previous'&&r.dx<0)).toBe(true)
  expect(Math.max(...samples.map(r=>Math.abs(r.dx)))).toBeLessThanOrEqual(5)
  expect(await bar.evaluate(el=>{
    const marker=el.querySelector('.tab-marker')
    return !marker || getComputedStyle(marker).display==='none' || getComputedStyle(marker,'::after').content==='none'
  })).toBe(true)
  await expect(current.locator('svg.ui-icon')).toHaveAttribute('data-icon','tab-catalog-active')
})
for(const reduced of [false,true])test('购物车 Sheet：底部实测、原生焦点、反向退场和快速重开 '+(reduced?'减少动态':'正常'),async({page},info)=>{
  await page.setViewportSize({width:320,height:600})
  await page.emulateMedia({reducedMotion:reduced?'reduce':'no-preference'})
  await shop(page);await page.goto('/products/16')
  const trigger=page.getByRole('button',{name:'购物车',exact:true})
  const dlg=page.getByRole('dialog',{name:'购物车',exact:true})
  await trigger.waitFor()
  const trace=await trigger.evaluate(async el=>{
    const d=document.querySelector<HTMLDialogElement>('dialog.cart-sheet')!
    function sample(stage:string){
      const s=getComputedStyle(d),r=d.getBoundingClientRect()
      return {t:performance.now(),stage,open:d.open,modal:d.matches(':modal'),shown:s.display!=='none',y:r.y,bottomGap:innerHeight-r.bottom,
        opacity:Number(s.opacity),transform:s.transform,backdrop:Number(getComputedStyle(d,'::backdrop').opacity),locked:getComputedStyle(document.documentElement).overflowY==='hidden'}
    }
    async function record(stage:string,ms:number){
      const start=performance.now(),rows=[]
      do {await new Promise(requestAnimationFrame);rows.push(sample(stage))}while(performance.now()-start<ms)
      return rows
    }
    el.focus();el.click()
    const enter=await record('enter',430)
    d.querySelector<HTMLButtonElement>('button')!.click()
    const exit=await record('exit',400)
    return [...enter,...exit]
  })
  await evidence(info,'sheet-raf',trace)
  const entering=trace.filter(x=>x.stage==='enter'),exit=trace.filter(x=>x.stage==='exit')
  const stable=entering.at(-1)!
  expect(Math.abs(stable.bottomGap)).toBeLessThan(2)
  expect(stable.modal&&stable.locked).toBe(true)
  expect(exit.at(-1)).toMatchObject({shown:false,modal:false,locked:false})
  const moving=exit.filter(x=>!x.modal&&x.shown&&x.opacity>0&&x.opacity<1)
  if(reduced){expect(moving).toHaveLength(0);expect(entering.every(f=>f.transform==='none')).toBe(true)}
  else{
    expect(moving.length).toBeGreaterThan(1)
    expect(moving.at(-1)!.y).toBeGreaterThan(moving[0].y)
    expect(moving.at(-1)!.opacity).toBeLessThan(moving[0].opacity)
  }
  await expect(trigger).toBeFocused()
  await trigger.click();await expect(dlg.getByRole('button',{name:'关闭'})).toBeFocused()
  await shot(page,info,'sheet-open')
  await page.keyboard.press('Escape')
  await trigger.focus();await page.keyboard.press('Enter')
  await expect(dlg).toBeVisible()
  await expect(page.locator('dialog:modal')).toHaveCount(1)
  await page.keyboard.press('Escape');await expect(trigger).toBeFocused()
  await expect(page.locator('dialog:modal')).toHaveCount(0)
})
test('按钮：去掉触摸高亮但键盘有焦点；底栏按住不缩放不跳图标',async({page},info)=>{
  await shop(page);await page.goto('/catalog')
  const nav=page.getByRole('navigation',{name:'主导航'}),link=nav.getByRole('link',{name:'消息',exact:true})
  await page.keyboard.press('Tab');await link.focus()
  const focused=await link.evaluate(el=>({visible:el.matches(':focus-visible'),outline:getComputedStyle(el).outlineStyle,hit:getComputedStyle(el).webkitTapHighlightColor}))
  expect(focused.visible).toBe(true);expect(focused.outline).not.toBe('none')
  expect(focused.hit).toBe('rgba(0, 0, 0, 0)')
  await shot(page,info,'keyboard-focus')
  const r=(await link.boundingBox())!
  await page.mouse.move(r.x+r.width/2,r.y+r.height/2);await page.mouse.down()
  try{await expect(link).toHaveCSS('transform','none')}finally{await page.mouse.up()}
})
test('Sheet 手势：滚动内容不起拖，短拉回弹，长拉关闭并归还焦点',async({page,context},info)=>{
  await shop(page);await page.goto('/products/16')
  const open=page.getByRole('button',{name:'购物车',exact:true}), dlg=page.getByRole('dialog',{name:'购物车'})
  await open.focus();await page.keyboard.press('Enter')
  await expect(dlg).toBeVisible()
  const cdp=await context.newCDPSession(page)
  const drag=async(x:number,y:number,dy:number,source:string)=>{
    await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x,y}]})
    for(const n of [1,2,3,4])await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x,y:y+dy*n/4}]})
    if(source==='heading'){
      await expect(dlg).toHaveAttribute('data-dragging','true')
      if(dy<64)await shot(page,info,'sheet-drag')
    }else await expect(dlg).not.toHaveAttribute('data-dragging','true')
    await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]})
  }
  const header=dlg.getByRole('heading',{name:'购物车'})
  // The native close button/contents are not grips. Test with real Chromium touch input.
  const point=async(loc:typeof header)=>{
    const rect=(await loc.boundingBox())!;return {x:rect.x+rect.width/2,y:rect.y+rect.height/2}
  }
  await expect.poll(()=>dlg.evaluate(el=>el.getAnimations().every(a=>a.playState!=='running'))).toBe(true)
  let p=await point(dlg.getByText('购物车还是空的'));await drag(p.x,p.y,36,'body')
  p=await point(header);await drag(p.x,p.y,38,'heading')
  await expect(dlg).toBeVisible();await expect(dlg).not.toHaveAttribute('data-dragging','true')
  await expect.poll(()=>dlg.evaluate(el=>el.getAnimations().every(a=>a.playState!=='running'))).toBe(true)
  p=await point(header);await drag(p.x,p.y,76,'heading')
  await expect(page.locator('dialog:modal')).toHaveCount(0)
  await expect(open).toBeFocused()
  await open.click();await expect(dlg).toBeVisible()
  await expect(dlg).not.toHaveAttribute('data-dragging','true')
})
test('原图失败：在原视窗重试同一图片，恢复后仍可 Esc 退出',async({page},info)=>{
  let available=false
  await shop(page)
  await page.route('**'+image,r=>available?r.continue():r.fulfill({status:404,body:''}))
  await page.goto('/products/16')
  const opener=page.getByRole('button',{name:'预览商品主图'})
  // Capture the actual first painted frames: DOMRect includes the entrance scale,
  // whereas offsetHeight measures the layout box whose size retry must preserve.
  await page.evaluate(()=>{
    const rows:{t:number;layout:number;paint:number;transform:string}[]=[]
    Object.assign(window,{galleryAuditFrames:rows})
    const sample=(t:number)=>{
      const el=document.querySelector<HTMLDialogElement>('dialog.gallery-preview[open]')
      if(el)rows.push({t,layout:el.offsetHeight,paint:el.getBoundingClientRect().height,transform:getComputedStyle(el).transform})
      if(rows.length<36 && (!rows.length||el))requestAnimationFrame(sample)
    }
    requestAnimationFrame(sample)
  })
  await opener.focus();await page.keyboard.press('Enter')
  const d=page.getByRole('dialog',{name:'商品图片预览'})
  await expect(d.getByRole('status')).toHaveText('原图暂时无法显示')
  const size=()=>d.evaluate(el=>({width:el.offsetWidth,height:el.offsetHeight}))
  const settled=async()=>{
    await d.evaluate(async el=>{await Promise.all(el.getAnimations().map(a=>a.finished.catch(()=>undefined)))})
    await expect(d).toHaveCSS('transform','none')
    return (await d.boundingBox())!
  }
  const box=await size(),before=await settled()
  await shot(page,info,'image-recovery')
  available=true;await d.getByRole('button',{name:'重新加载图片'}).click()
  await expect.poll(()=>d.getByRole('img').evaluate((img:HTMLImageElement)=>img.naturalWidth)).toBeGreaterThan(0)
  expect(await size()).toEqual(box)
  const after=await settled()
  for(const key of ['width','height','x','y'] as const)expect(Math.abs(after[key]-before[key])).toBeLessThan(2)
  const frames=await page.evaluate(()=>(window as unknown as {galleryAuditFrames:{layout:number;paint:number}[]}).galleryAuditFrames)
  await evidence(info,'gallery-layout-paint',{box,before,after,frames})
  expect(frames.length).toBeGreaterThan(1)
  expect(frames.every(f=>f.layout===box.height)).toBe(true)
  await expect(d.getByRole('button',{name:'关闭预览'})).toBeFocused()
  await page.keyboard.press('Escape')
  await expect(d).not.toBeVisible()
  await expect(page.locator('dialog:modal')).toHaveCount(0)
  await expect(opener).toBeFocused()
})
test('导航提示：单条非模态错误不拦输入，不永久悬浮',async({page},info)=>{
  await shop(page);await page.goto('/catalog')
  await page.route(/ConversationListView(?:-[^/]+\.js|\.vue)(?:\?.*)?$/,r=>r.abort())
  await page.getByRole('navigation',{name:'主导航'}).getByRole('link',{name:'消息',exact:true}).click()
  const message=page.getByRole('status').filter({hasText:'页面未打开'})
  await expect(message).toHaveCount(1);await expect(message).toHaveCSS('pointer-events','none')
  await expect(page.locator('dialog:modal')).toHaveCount(0)
  await shot(page,info,'route-notice')
  await expect(message).toHaveCount(0,{timeout:7000})
  await expect(page).toHaveURL(/\/catalog$/)
})
test('减少动态：真实按钮按住不再被高优先级 active 规则缩放',async({page})=>{
  await page.emulateMedia({reducedMotion:'reduce'})
  await shop(page);await page.goto('/products/16')
  const button=page.getByRole('button',{name:'购物车',exact:true})
  const r=(await button.boundingBox())!
  await page.mouse.move(r.x+r.width/2,r.y+r.height/2);await page.mouse.down()
  try{await expect(button).toHaveCSS('transform','none');await expect(button).toHaveCSS('opacity','0.78')}
  finally{await page.mouse.up()}
})
