import {homeBootstrap} from './homeBootstrap'
import {expect,type Page} from '@playwright/test'
import {fileURLToPath} from 'node:url'

// Only Playwright imports this file. No storage, credentials or network data
// is copied from a real account. Native images use the shipped, local assets.
const site='/api/system/config/site',theme='/api/system/config/theme'
const policy={id:'default',userSwitchEnabled:'true',userThemeOptions:'default,dark'}
const envelope=(data:unknown)=>({json:{code:200,data}})
const rows=(records:unknown[])=>({records,total:records.length,pages:1})
export async function installNoticeReplies(page:Page){
  await page.route('**/api/**',r=>{
    const u=new URL(r.request().url())
    expect(r.request().method()).toBe('GET')
    expect(r.request().headers().authorization).toBeUndefined()
    if(u.pathname==='/api/public/bootstrap')return r.fulfill(envelope(homeBootstrap({site:{notice_popup_every_visit:'false'}})))
    return r.fulfill(envelope(u.pathname===site?(u.searchParams.get('view')==='age-confirmation'?{age_confirmation_enabled:'false'}:{notice_popup_every_visit:'false'}):
      u.pathname===theme?policy:u.pathname==='/api/system/notice/active'?[
        {id:31,title:'活动说明',updatedAt:'r1',popupDisplay:1,content:'<p>开放时段与预约须知。</p>'.repeat(80)},
        {id:32,title:'近期安排',updatedAt:'r2',popupDisplay:0,content:'<p>周末开放。</p>'},
    ]:[]))
  })
}
export const mediaRecords={PRODUCT:31,EMPTY_PRODUCT:32,REVIEW_PRODUCT:33,PLAYER:49,WITHDRAW:81}
export async function installMediaReplies(page:Page){
  const photos=['/file/overlay-escort.webp','/file/overlay-squad.webp']
  for(const [i,url] of photos.entries())await page.route('**'+url,r=>r.fulfill({
    contentType:'image/webp',path:fileURLToPath(new URL(i?'./covers/squad.webp':'./covers/escort.webp',import.meta.url)),
  }))
  const player={id:49,nickname:'相册测试',albumImages:JSON.stringify(photos),canOrder:true,isOnline:1}
  const proof={id:81,amount:'1.00',status:'COMPLETED',proofImage:'protected-fixture'}
  const replies:Record<string,unknown>={
    [theme]:policy,[site]:{age_confirmation_enabled:'false'},
    '/api/app/product/31':{id:31,name:'媒体训练',price:'12.00',coverImage:photos[0],images:JSON.stringify([photos[1]])},
    '/api/app/product/32':{id:32,name:'无照片训练',price:'12.00'},
    '/api/app/product/33':{id:33,name:'评价训练',price:'12.00'},
    '/api/order/review/product/33':rows([{id:18,userNickname:'评价测试',content:'本地测试',rating:5,images:JSON.stringify(photos)}]),
    '/api/app/players':rows([player]),'/api/app/players/49':player,
    '/api/player/withdraw':rows([proof]),'/api/player/withdraw/81':proof,
  }
  await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':player','local-overlay-player'))
  await page.routeWebSocket('**/ws/chat',()=>{})
  await page.route('**/api/**',r=>{
    const path=new URL(r.request().url()).pathname
    expect(r.request().method()).toBe('GET')
    if(path.startsWith('/api/player/withdraw'))expect(r.request().headers().authorization).toBe('Bearer local-overlay-player')
    if(path==='/api/player/withdraw/81/proof')return r.fulfill({contentType:'image/png',path:fileURLToPath(new URL('../../public/static/images/delta-default-avatar.png',import.meta.url))})
    return r.fulfill(envelope(replies[path]??(path.endsWith('/skus')?{required:false,items:[]}:[])))
  })
}
