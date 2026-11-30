import {homeBootstrap} from './fixtures/homeBootstrap'
import { expect } from '@playwright/test'
import { test, fixtureApi } from './apiFixture'
import { resolve } from 'node:path'
import { mkdirSync } from 'node:fs'

const cover=(i:number)=>'/file/layout-cover-'+i+'.webp', portrait=(i:number)=>'/file/layout-avatar-'+i+'.webp'
const products=['新手体验单','双人护航体验','小队护航体验','娱乐陪玩体验'].map((name,i)=>({id:i+1,name,price:[1,9.9,29.9,19.9][i],subtitle:['客服一对一跟进','主打手可邀请队友协同上分','小队协同服务','轻松开黑'][i],coverImage:cover(i),reviewCount:1,avgRating:4.9,serviceDuration:'约 30–60 分钟',serviceMethod:'游戏内组队服务',serviceNotice:'请按约定时间上线',serviceContent:'双人组队护航，按约定时段安排服务',salesCount:18}))
const players=['夜羽','星河','阿梨','Zero','北辰'].map((nickname,i)=>({id:i+1,nickname,avatar:portrait(i%4),levelName:'护航',avgRating:4.9,orderCount:120+i,isOnline:i===3?0:1,canOrder:i!==3,skillTags:'陪玩,护航'}))
for(const width of [320,390,440]) for(const [slug,path,ready] of [['home','/','新手体验单'],['catalog','/catalog?parent=1','双人护航体验'],['players','/players','夜羽'],['messages','/messages','星河'],['account','/account','KK玩家'],['product','/products/2','双人护航体验']]){
  test('手机布局与真实入口 · '+width+' · '+slug,async({page})=>{
    await page.setViewportSize({width,height:width===440?956:width===390?844:660})
    await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','ui-fixture-only'))
    await page.route('**/file/layout-*.webp',r=>{
      const i=Number(r.request().url().match(/avatar-(\d+)/)?.[1]),j=Number(r.request().url().match(/cover-(\d+)/)?.[1])
      return r.fulfill({contentType:'image/webp',path:Number.isInteger(i)?resolve('public/static/images/demo-player-'+['yeyu','xinghe','beichen','zero'][i]+'.webp'):resolve('e2e/fixtures/covers/'+['controller','escort','squad','headset'][j]+'.webp')})
    })
    await fixtureApi(page,r=>{
      const p=new URL(r.request().url()).pathname
      const site={site_name:'三角洲服务商城',site_subtitle:'护航 · 陪玩 · 训练 · 挑战',order_purchase_enabled:'true'}
      const categories=['护航服务','陪玩服务','技术训练','趣味挑战'].map((name,i)=>({id:i+1,name,children:i===0?[{id:9,name:'单人护航'},{id:10,name:'双人护航'}]:[]}))
      const data=p==='/api/public/bootstrap'?homeBootstrap({site,products,categories:categories.map(({id,name,children})=>({id,name,hasChildren:children.length>0}))}):
        p.endsWith('/config/site')?site:p.endsWith('/category/tree')?categories:
        p.endsWith('/recommend/categories')?[{id:1,name:'精选体验'},{id:2,name:'技术训练'}]:
        p.endsWith('/product/list')?{records:products,pages:1}:
        p.endsWith('/app/product/2')?{product:products[1],categoryName:'护航服务'}:
        p.endsWith('/app/players/layout')?{layout:'list',licensed:true}:
        p.endsWith('/app/players/categories')?[{id:1,name:'护航'}]:
        p.endsWith('/app/players')?{records:players,pages:1}:
        p.endsWith('/chat/session/list')?players.slice(0,4).map((x,i)=>({id:x.id,targetName:x.nickname,avatar:x.avatar,lastMessage:['关于双人护航的详情我再确认下～','好的，按你说的配置来安排。','有任何服务问题都可以联系我。','我已经把账号信息发你了。'][i],unreadCount:i===0?2:0,lastMessageAt:'2026-11-14 09:36:00'})):
        p.endsWith('/message/remind')?{systemUnread:1,messageUnread:2}:
        p.endsWith('/user/profile')?{id:10086420,nickname:'KK玩家',avatar:portrait(0)}:
        p.endsWith('/user/wallet')?{balance:'199.00'}:
        p.endsWith('/review/product/2')?{records:[{id:1,userNickname:'星海旅人',userAvatar:portrait(1),rating:5,content:'配合很默契，按约定完成了服务。',createdAt:'2026-11-14',images:[cover(1),cover(2),cover(3)]}],pages:1}:[]
      return r.fulfill({json:{code:200,data}})
    })
    await page.goto(path)
    await expect(page.getByText(ready,{exact:true}).first()).toBeVisible()
    await page.evaluate(async()=>{await document.fonts.ready;await Promise.all(Array.from(document.images).filter(i=>i.getBoundingClientRect().top<innerHeight).map(i=>i.decode().catch(()=>{})))})
    expect(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1)).toBeTruthy()
    if(slug!=='product')await expect(page.getByRole('navigation',{name:'主导航'})).toBeInViewport()
    const dir=process.env.DELTA_VISUAL_DIR
    if(dir){const target=width===390?dir:resolve(dir,String(width));mkdirSync(target,{recursive:true});await page.screenshot({path:resolve(target,slug+'.png'),animations:'disabled',scale:'css'})}
  })
}
