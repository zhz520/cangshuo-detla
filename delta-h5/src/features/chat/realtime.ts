import { computed, inject, onScopeDispose, provide, ref, watch, type InjectionKey } from 'vue'
import type { ChatActor } from './api'

/** Pushes are invalidation hints. Authenticated HTTP is the source of all rendered messages. */
type LiveReason = 'initial-connect' | 'reconnect'
type Listener = (sessionId?: string, reason?: LiveReason) => void
function connect(actor: () => ChatActor, token: () => string, refresh: Listener) {
  const connected = ref(false)
  let socket: WebSocket | undefined
  let retry = 0, lastPong=0, authenticatedOnce=false
  let reconnect: ReturnType<typeof setTimeout> | undefined
  let heartbeat: ReturnType<typeof setInterval> | undefined
  let authTimer: ReturnType<typeof setTimeout> | undefined
  let disposed = false
  function clearSocketTimers() { clearInterval(heartbeat); clearTimeout(authTimer) }
  function stop() {
    clearTimeout(reconnect); clearSocketTimers(); connected.value = false
    const old = socket; socket = undefined; old?.close()
  }
  // 认证与消息回调只对创建连接时的角色和凭据生效；身份改变后丢弃旧连接的消息。
  function open() {
    const credential = token()
    if (disposed || !credential || socket || !navigator.onLine || typeof WebSocket==='undefined') return
    const endpoint = new URL('/ws/chat', location.origin)
    endpoint.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
    const connection = socket = new WebSocket(endpoint)
    authTimer=setTimeout(() => connection.close(), 8000)
    const role=actor()
    const current = () => connection === socket && credential === token() && role===actor()
    connection.onopen = () => {
      if (current()) connection.send(JSON.stringify({ type: 'auth', token: credential, chatRole: role.toUpperCase() }))
    }
    connection.onmessage = e => {
      if (!current() || typeof e.data !== 'string') return
      let packet: { type?: string; success?: boolean; id?: unknown; sessionId?: unknown } | null
      try { packet=JSON.parse(e.data) } catch { return }
      if (!packet) return
      if (packet.type === 'auth' && packet.success === true && !connected.value) {
        connected.value=true; retry=0; lastPong=Date.now(); clearTimeout(authTimer)
        const reason = authenticatedOnce ? 'reconnect' : 'initial-connect'
        authenticatedOnce=true
        refresh(undefined,reason)
        heartbeat=setInterval(() => {
          if (!current() || connection.readyState !== WebSocket.OPEN) return
          if (Date.now()-lastPong>50000) { connection.close(); return }
          connection.send('{"type":"ping"}')
        }, 20000)
      } else if (connected.value && packet.type === 'pong') lastPong=Date.now()
      else if (connected.value && packet.type === 'workbench_changed') refresh('workbench')
      else if (connected.value && packet.id && /^[1-9]\d{0,18}$/.test(String(packet.sessionId))) refresh(String(packet.sessionId))
    }
    connection.onclose = event => {
      if (!current()) return
      const hadAuth=connected.value
      socket=undefined; clearSocketTimers(); connected.value=false
      // A clean close of an authorized socket may mean another tab took over; do not fight it.
      if ((!hadAuth || event.code !== 1000) && retry < 4 && navigator.onLine)
        reconnect=setTimeout(open,1000 * 2 ** retry++)
    }
  }
  const recover = () => {
    if (!token() || document.visibilityState === 'hidden') return
    refresh()
    // Visibility refresh uses HTTP without taking over a healthy socket in another tab.
  }
  function reconnectNow() { stop(); retry=0; open(); recover() }
  if(import.meta.env.SSR)return { connected, reconnectNow }
  const fallback=setInterval(() => { if (!connected.value && navigator.onLine) recover() }, 18000)
  watch([actor,token], () => { stop(); retry=0; authenticatedOnce=false; open() }, { immediate:true, flush:'sync' })
  window.addEventListener('online',reconnectNow)
  document.addEventListener('visibilitychange',recover)
  onScopeDispose(() => {
    disposed=true; stop(); clearInterval(fallback)
    window.removeEventListener('online',reconnectNow)
    document.removeEventListener('visibilitychange',recover)
  })
  return { connected, reconnectNow }
}

// The server owns one chat socket per identity. Views subscribe to the shell
// connection rather than opening a new socket that kicks the shell offline.
function hub(actor:()=>ChatActor, token:()=>string, changed:Listener) {
  const listeners=new Set<Listener>()
  const live=connect(actor,token,(hint,reason)=>{
    changed(hint,reason)
    for(const notify of listeners)notify(hint,reason)
  })
  return {actor,token,listeners,...live}
}
const key:InjectionKey<ReturnType<typeof hub>>=Symbol('chat-live')
export function provideChatLive(actor:()=>ChatActor, token:()=>string, changed:Listener){
  provide(key,hub(actor,token,changed))
}
export function useChatLive(role:ChatActor,token:()=>string,refresh:Listener){
  const shared=inject(key)!
  const active=()=>!!token() && shared.actor()===role && shared.token()===token()
  const listen:Listener=(hint,reason)=>{if(active())refresh(hint,reason)}
  shared.listeners.add(listen);onScopeDispose(()=>shared.listeners.delete(listen))
  return {connected:computed(()=>active()&&shared.connected.value),reconnectNow:()=>{if(active())shared.reconnectNow()}}
}
