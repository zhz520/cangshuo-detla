import { ref, watch, onScopeDispose } from 'vue'
import { chatMessageList, chatMarkRead } from '@/api/chat'
import { sendWsMessage } from '@/utils/websocket'
import { ElMessage } from '@/utils/confirmation-service'

const idOf = value => value == null ? null : String(value)
const sameId = (a,b) => idOf(a) !== null && idOf(a) === idOf(b)
const echoes = (pending, msg) => pending.localPending && pending.senderType===msg.senderType &&
  sameId(pending.senderId,msg.senderId) && pending.type===msg.type && pending.content===msg.content &&
  Math.abs(new Date(pending.createdAt)-new Date(msg.createdAt))<5000

// The store owns the connection. This composable owns only the visible thread;
// an HTTP read or an upload from an earlier selection must not change it.
export function useChatWebSocket({store,user,senderType,onListChange,onRead,scroll}) {
  const currentSession=ref(null), messages=ref([]), historyError=ref(''), historyBusy=ref(false)
  let selection=0, request=0, localId=0
  const current = ticket => !!currentSession.value && ticket===selection
  const ticket = () => selection
  function select(s) {
    selection++;currentSession.value=s;messages.value=[];historyError.value='';historyBusy.value=true
    return selection
  }
  function merge(rows,msg) {
    let i=rows.findIndex(m=>sameId(m.id,msg.id))
    if(i<0 && !msg.localPending)i=rows.findIndex(m=>echoes(m,msg))
    if(i<0)rows.push(msg)
    else if(!msg.localPending)rows[i]=msg
  }
  async function load() {
    const t=ticket(), sid=currentSession.value?.id, serial=++request
    if(sid==null)return
    historyBusy.value=true;historyError.value=''
    try {
      const res=await chatMessageList({sessionId:sid,pageNum:1,pageSize:100})
      if(!current(t)||serial!==request)return
      // Messages arriving over WS while history was pending are not discarded.
      const live=[...messages.value], history=[...(res.data?.records||[])].reverse()
      const combined=[]
      for (const item of history) {
        const remaining=live.findIndex(m=>sameId(m.id,item.id)||echoes(m,item))
        if(remaining>=0)live.splice(remaining,1)
        merge(combined,item)
      }
      for(const item of live)merge(combined,item)
      messages.value=combined;scroll()
      if(!sameId(store.currentSessionId,sid))return
      await chatMarkRead(sid).catch(()=>{})
      if(current(t)){onRead();onListChange()}
    } catch {
      if(current(t)&&serial===request)historyError.value='消息加载失败，请重试'
    } finally {
      if(current(t)&&serial===request)historyBusy.value=false
    }
  }
  function send(type,content,t=ticket()) {
    if(!current(t)||!sameId(store.currentSessionId,currentSession.value.id)||currentSession.value.status==='CLOSED')return false
    const sessionId=currentSession.value.id, senderId=user.adminId
    if(!sendWsMessage({action:'send',sessionId,senderType,senderId,chatRole:senderType,type,content})){
      ElMessage.error('WebSocket未连接，请稍后重试');return false
    }
    const now=new Date(),pad=n=>String(n).padStart(2,'0')
    const createdAt=now.getFullYear()+'-'+pad(now.getMonth()+1)+'-'+pad(now.getDate())+' '+pad(now.getHours())+':'+pad(now.getMinutes())+':'+pad(now.getSeconds())
    messages.value.push({id:'pending-'+(++localId),localPending:true,sessionId,senderType,senderId,type,content,createdAt})
    scroll();return true
  }
  watch(()=>store.newMessage,msg=>{
    if(!msg)return
    if(sameId(msg.sessionId,currentSession.value?.id)){merge(messages.value,msg);scroll()}
    onListChange()
  })
  onScopeDispose(()=>{selection++;store.currentSessionId=null})
  return {currentSession,messages,historyBusy,historyError,select,load,send,ticket,current}
}
