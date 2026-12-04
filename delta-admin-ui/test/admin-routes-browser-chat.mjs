import assert from 'node:assert/strict'
import { ok } from './admin-routes-browser-fixture.mjs'

// Only the transport is replaced. The sidebar, mobile back control, message
// stream, order dialog and role-specific API requests are the built application.
export async function runChatContext({visit,h5,at}) {
  {
    const room = '/common/chat/session/75', conversation = {id:75,id1:1000000001,id2:3000000002,
      targetName:'合成交接会话',status:'ACTIVE',type:'USER_CS'}
    const next = {id:3,name:'合成晚班',online:true,onShift:false,start:'20:00',end:'03:00'}
    let completed=false, version=2
    const attempts=[]
    await visit('chat handoff: stale version requires reload; next shift receives only one confirmed transfer', {auth:'cs',override:({pathname,method,req})=>{
      if (method === 'GET' && pathname === '/cs/chat/sessions') return ok({records:completed?[]:[conversation]})
      if (pathname === '/common/chat/message/list') return ok({records:[]})
      if (pathname === '/common/chat/message/read') return ok(null)
      if (pathname === room+'/handoff-context') return ok({note:'',orderIds:[]})
      if (pathname === room+'/transfer-options') return ok({version,online:[next],shortcuts:[next]})
      if (method === 'POST' && pathname === room+'/transfer') {
        const body=req.postDataJSON()
        attempts.push(body)
        if (attempts.length===1) {version++;return {status:409,body:{code:409,msg:'该会话归属已变化'}}}
        assert.deepEqual(body,{targetCsId:3,version:3,note:'合成备注'})
        completed=true;return ok(null)
      }
    }},async page=>{
      await page.goto(at('/chat/service'))
      await page.getByRole('button',{name:/合成交接会话/}).click()
      await page.getByRole('button',{name:'转接聊天',exact:true}).click()
      const dialog=page.getByRole('dialog',{name:'转接聊天'})
      const shortcut=dialog.getByRole('button',{name:/交接班.*合成晚班/})
      await shortcut.click()
      await dialog.getByRole('button',{name:'重新加载'}).waitFor()
      assert.equal(await shortcut.isDisabled(),true)
      assert.deepEqual(attempts,[{targetCsId:3,version:2,note:''}])
      await dialog.getByRole('button',{name:'重新加载'}).click()
      await dialog.locator('textarea').fill('合成备注')
      await shortcut.click()
      await dialog.waitFor({state:'hidden'})
      await page.getByRole('button',{name:/合成交接会话/}).waitFor({state:'detached'})
      assert.equal(attempts.length,2)
    })
  }
  const ids=[72001,72002], names=['甲会话','乙会话']
  const sessions=ids.map((id,i)=>({id,targetName:names[i],type:'USER_CS',status:'OPEN'}))
  const makeLatch=()=>{let release;const promise=new Promise(r=>{release=r});return {release,promise}}
  const slow=makeLatch(), seen=[], orderReads=[]
  await visit('chat context: late history cannot replace another conversation; order actions use the displayed card', {
    auth:'cs', override:async({method,pathname,req})=>{
      const q=new URL(req.url()).searchParams
      if(method==='GET'&&pathname==='/cs/chat/sessions')return ok({records:sessions})
      if(method==='POST'&&pathname==='/common/chat/message/read'){seen.push(q.get('sessionId'));return ok(null)}
      if(method==='GET'&&pathname==='/common/chat/message/list'){
        const id=Number(q.get('sessionId'));assert(ids.includes(id))
        if(id===ids[0])await slow.promise
        const rows=[{id:101,sessionId:id,type:'TEXT',senderType:'USER',content:id===ids[0]?'甲的留言':'乙的留言'}]
        if(id===ids[1])rows.push({id:102,sessionId:id,type:'ORDER',senderType:'USER',content:JSON.stringify({id:73,orderNo:'QA-73',productName:'乙的订单卡',status:'PAID',amount:13})})
        return ok({records:rows})
      }
      if(method==='GET'&&['/cs/order/73','/cs/order/73/progress'].includes(pathname)){
        orderReads.push(pathname)
        return ok(pathname.endsWith('/progress')?[{id:4,content:'乙订单进度'}]:{id:73,orderNo:'QA-73',productName:'乙的商品',status:'PAID'})
      }
    }
  },async page=>{
    try{
      await page.goto(at('/chat/service'))
      const historyRequest=page.waitForRequest(r=>r.url().includes('/common/chat/message/list')&&new URL(r.url()).searchParams.get('sessionId')===String(ids[0]))
      await page.getByRole('button',{name:/甲会话/}).click();await historyRequest
      await page.getByRole('textbox',{name:'回复内容'}).fill('只属于甲的未发送草稿')
      if(h5)await page.getByRole('button',{name:'返回会话列表'}).click()
      await page.getByRole('button',{name:/乙会话/}).click()
      await page.getByText('乙的留言',{exact:true}).waitFor()
      assert.equal(await page.getByRole('textbox',{name:'回复内容'}).inputValue(),'','a draft cannot be sent to the wrong conversation')
      const arrived=page.waitForResponse(r=>r.url().includes('/common/chat/message/list')&&new URL(r.url()).searchParams.get('sessionId')===String(ids[0]))
      slow.release();await (await arrived).finished()
      await page.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r))))
      assert.equal(await page.getByText('甲的留言',{exact:true}).count(),0,'late history from previous session')
      await page.getByText('乙的订单卡',{exact:true}).click()
      const dialog=page.getByRole('dialog',{name:'订单详情'})
      await dialog.getByText('乙订单进度',{exact:true}).waitFor()
      assert.deepEqual(orderReads.sort(),['/cs/order/73','/cs/order/73/progress'])
      await dialog.getByRole('button',{name:/close|关闭/i}).first().click()
      await dialog.waitFor({state:'hidden'})
      assert.deepEqual(seen,[String(ids[1])],'only mark a history as read after displaying it')
      if(h5)await page.getByRole('button',{name:'返回会话列表'}).click()
      await page.getByRole('button',{name:/甲会话/}).click()
      await page.getByText('甲的留言',{exact:true}).waitFor()
      assert.equal(await page.getByRole('textbox',{name:'回复内容'}).inputValue(),'只属于甲的未发送草稿')
    }finally{slow.release()}
  })
  const upload=makeLatch(), frames=[], freshImage='data:image/gif;base64,R0lGODlhAQABAAD/ACwAAAAAAQABAAACADs='
  let uploads=0
  await visit('chat context: late multipart completion cannot forward to B; same text from separate senders stays distinct', {
    auth:'cs', override:async({method,pathname,req})=>{
      if(method==='GET'&&pathname==='/cs/chat/sessions')return ok({records:sessions})
      if(method==='GET'&&pathname==='/common/chat/message/list')return ok({records:[]})
      if(method==='POST'&&pathname==='/common/file/upload'){
        assert.match(req.headers()['content-type'],/^multipart\/form-data;.*boundary=/)
        if(++uploads===1)await upload.promise
        return ok(freshImage)
      }
    }
  },async page=>{
    let socket
    const authenticated=page.waitForEvent('console',{predicate:m=>m.text()==='[WS] authenticated',timeout:12000})
    await page.routeWebSocket('**/ws/chat',ws=>{
      socket=ws
      ws.onMessage(raw=>{
        const m=JSON.parse(String(raw))
        if(m.type==='auth')ws.send(JSON.stringify({type:'auth',success:true}))
        else if(m.action==='send')frames.push(m)
      })
    })
    const file={name:'isolated.gif',mimeType:'image/gif',buffer:Buffer.from(freshImage.split(',')[1],'base64')}
    const uploadRequest=r=>new URL(r.url()).pathname.endsWith('/common/file/upload')
    try{
      await page.goto(at('/chat/service'))
      await authenticated
      socket.send(JSON.stringify({type:'workbench_changed',handoff:'received'}))
      const toast=page.locator('.el-notification').filter({hasText:'已接手会话'})
      await toast.waitFor()
      await toast.getByText('可在在线回复中查看交接记录。').waitFor()
      assert.equal(await toast.evaluate(el=>getComputedStyle(el).position),'fixed')
      await page.getByRole('button',{name:/甲会话/}).click()
      const began=page.waitForRequest(uploadRequest)
      await page.locator('input[type=file]').setInputFiles(file);await began
      if(h5)await page.getByRole('button',{name:'返回会话列表'}).click()
      await page.getByRole('button',{name:/乙会话/}).click()
      const returned=page.waitForResponse(uploadRequest);upload.release();await(await returned).finished()
      const text='相同文本，两个发送人'
      await page.getByRole('textbox',{name:'回复内容'}).fill(text)
      await page.getByRole('textbox',{name:'回复内容'}).press('Enter')
      const bubbles=page.locator('.msg-bubble').filter({hasText:text})
      await bubbles.first().waitFor()
      const flush=()=>page.evaluate(()=>new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r))))
      await flush()
      assert.deepEqual(frames.map(m=>[m.type,m.sessionId]),[['TEXT',ids[1]]])
      const own=frames[0], createdAt=new Date().toISOString()
      // Foreign first: text alone cannot acknowledge a pending message from the operator.
      socket.send(JSON.stringify({...own,id:351,senderType:'USER',senderId:123,createdAt}))
      await bubbles.nth(1).waitFor()
      socket.send(JSON.stringify({...own,id:352,createdAt}))
      socket.send(JSON.stringify({...own,type:'TEXT',content:'确认回执已处理',id:353,createdAt}))
      await page.getByText('确认回执已处理',{exact:true}).waitFor()
      assert.equal(await bubbles.count(),2)
      const fresh=page.waitForResponse(uploadRequest)
      await page.locator('input[type=file]').setInputFiles(file);await(await fresh).finished()
      await page.locator('.chat-messages .el-image').first().waitFor()
      await flush()
      assert.equal(uploads,2)
      assert.deepEqual(frames.map(m=>[m.type,m.sessionId]),[['TEXT',ids[1]],['IMAGE',ids[1]]])
    }finally{upload.release()}
  })
}
