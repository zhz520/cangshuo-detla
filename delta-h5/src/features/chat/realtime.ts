import { onScopeDispose, ref, watch } from 'vue'
import type { ChatActor } from './api'

/** Pushes are invalidation hints. Authenticated HTTP is the source of all rendered messages. */
type LiveReason = 'initial-connect' | 'reconnect'
export function useChatLive(role: ChatActor, token: () => string, refresh: (sessionId?: string, reason?: LiveReason) => void) {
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
  function open() {
    const credential = token()
    if (disposed || !credential || socket || !navigator.onLine) return
    const endpoint = new URL('/ws/chat', location.origin)
    endpoint.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
    const connection = socket = new WebSocket(endpoint)
    authTimer=setTimeout(() => connection.close(), 8000)
    const current = () => connection === socket && credential === token()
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
  const fallback=setInterval(() => { if (!connected.value && navigator.onLine) recover() }, 18000)
  watch(token, () => { stop(); retry=0; authenticatedOnce=false; open() }, { immediate:true, flush:'sync' })
  window.addEventListener('online',reconnectNow)
  document.addEventListener('visibilitychange',recover)
  onScopeDispose(() => {
    disposed=true; stop(); clearInterval(fallback)
    window.removeEventListener('online',reconnectNow)
    document.removeEventListener('visibilitychange',recover)
  })
  return { connected, reconnectNow }
}
