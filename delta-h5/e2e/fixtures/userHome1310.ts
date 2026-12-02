import { resolve } from 'node:path'
import { expect, type Page } from '@playwright/test'
import { fixtureApi } from '../apiFixture'

export async function userHomeFixture(page:Page, options:{owner?:boolean;theme?:string;empty?:boolean;hidden?:boolean;retry?:boolean}={}){
  const id='9007199254740993', calls:string[]=[], saves:unknown[]=[], issues:string[]=[]
  let failOnce=options.retry
  const profile={id:Number(id),uid:id,nickname:'本人昵称',avatar:'',bio:'私有资料签名',publicShowReviews:!options.hidden,publicShowFollows:!options.hidden}
  const tier={name:'极光皇冠',rank:8,code:'AURORA',iconKey:'lv8',minSpend:100}
  const player={playerId:'74',nickname:'北辰',levelName:'精英',onlineStatus:true,avgRating:4.8}
  if(options.owner)await page.addInitScript(()=>localStorage.setItem('delta-h5:session:'+location.host+':user','fixture-home'))
  await page.routeWebSocket('**/ws/**',()=>{})
  await fixtureApi(page,route=>{
    const req=route.request(), url=new URL(req.url()), p=url.pathname.slice(4)
    const ok=(data:unknown)=>route.fulfill({json:{code:200,data}})
    if(p.startsWith('/app/users/')){
      expect(req.method()).toBe('GET')
      expect(req.headers().authorization).toBeUndefined()
      const list=p.split('/').pop(), num=Number(url.searchParams.get('pageNum'))
      calls.push(list==='home'?'home':list+':'+num)
      if(p==='/app/users/'+id+'/home')return ok({id,nickname:'公开昵称',bio:profile.bio==='私有资料签名'?'公开签名':profile.bio,
        membership:tier,playerCard:player,companionDays:26,reviewCount:options.empty?0:11,followingCount:options.empty?0:11,
        showReviews:profile.publicShowReviews,showFollows:profile.publicShowFollows})
      if(p==='/app/users/'+id+'/reviews'||p==='/app/users/'+id+'/follows'){
        const reviews=list==='reviews'
        expect(reviews?profile.publicShowReviews:profile.publicShowFollows).toBe(true)
        expect(url.searchParams.get('pageSize')).toBe('10')
        if(options.empty)return ok({rows:[],total:0})
        if(failOnce && num===2 && reviews){failOnce=false;return route.fulfill({status:503,json:{code:503,msg:'列表暂不可用'}})}
        return ok({total:11,rows:Array.from({length:num===1?10:1},(_,i)=>{
          const n=(num-1)*10+i+1
          return reviews?{id:String(n),rating:5,content:'公开评价内容 '+n,createdAt:'2026-10-01',images:n===1?['/file/home-shot.webp']:[],
            productId:'31',productName:'训练服务',playerId:'74',playerNickname:'北辰'}:{...player,playerId:String(100+n),nickname:'关注打手 '+n,onlineStatus:n===1}
        })})
      }
    }
    if(p==='/user/profile' || p==='/user/membership' || p==='/player/apply/status'){
      expect(options.owner).toBe(true);expect(req.headers().authorization).toBe('Bearer fixture-home')
      if(p==='/user/profile'){
        if(req.method()==='PUT'){saves.push(req.postDataJSON());Object.assign(profile,req.postDataJSON())}
        return ok(profile)
      }
      return ok(p==='/user/membership'?{enabled:true,tier,netSpend:150,nextThreshold:200,nextTier:{name:'下一等级',minSpend:200}}:{registered:true,status:'ACTIVE'})
    }
    if(p==='/order/review/product/31'||p==='/app/players/111/reviews')return ok({pages:0,records:[]})
    if(p==='/product/flash-sale/active')return ok([])
    if(p==='/app/players/111')return ok({id:111,nickname:'关注打手 11',isOnline:0})
    if(p==='/app/players/74')return ok({id:74,nickname:'北辰'})
    if(p==='/app/players/74/reviews')return ok({records:[{id:'1',userId:id,userNickname:'公开昵称',anonymous:false,customerMembership:tier,content:'来自服务评价'}],pages:1})
    if(p==='/app/product/31')return ok({id:31,name:'训练服务',productName:'训练服务'})
    if(['/workbench/summary','/user/wallet','/system/config/site','/user/auth/login-policy'].includes(p))return ok({})
    if(p==='/system/notice/active')return ok([])
    issues.push(req.method()+' '+p)
    return route.fulfill({status:404,json:{code:404,msg:'未登记的测试接口'}})
  })
  await page.route('**/api/system/config/theme',route=>route.fulfill({json:{code:200,data:{id:options.theme??'default',userSwitchEnabled:'false'}}}))
  await page.route('**/file/home-shot.webp',route=>route.fulfill({contentType:'image/webp',path:resolve('e2e/fixtures/covers/controller.webp')}))
  page.on('pageerror',err=>issues.push(err.message))
  return {id,calls,saves,issues}
}
