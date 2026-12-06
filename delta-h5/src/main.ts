import { createApp,createSSRApp } from 'vue'
import {initialHomeKey,singleHome} from './ssr/initialHome'
import {loadHomeView} from './app/homeViewCode'
import {bindSessionGuard,maintenanceEvent} from './integrations/http'
import {useSession} from './integrations/session'
import { createPinia } from 'pinia'
import App from './App.vue'
import { finishEntryPolicy,prepareEntryPolicy } from './app/entryPolicy'
import { refreshTheme } from './app/theme'
import { discard } from './app/homeWindow'
import { legacyDestination } from './app/legacy'
import { createAppRouter } from './app/routes'
import { getNoticeAttempt } from './features/account/wechat'
import { rememberReferral } from './features/account/referral'
import './styles.css'
import { installCenterDrag } from '../../contracts/center-modal-gesture'
import { closeChoice } from './shared/choiceLifecycle'
import { installListScrollReveal } from './shared/scrollReveal'

const redirect = legacyDestination(location.pathname, location.search, location.hash)
if (redirect) history.replaceState(history.state, '', redirect)
else if (location.pathname === '/' && getNoticeAttempt() && new URLSearchParams(location.search).has('code'))
  history.replaceState(history.state, '', '/account/wechat-notifications' + location.search)
if(location.pathname==='/'){
  const query=new URLSearchParams(location.search)
  rememberReferral(query.get('invite')??query.get('inviteCode'))
}
const router = createAppRouter()
// Start the public read in parallel with the first route chunk. Don't lose a real
// maintenance response just because the shell has not yet installed its listener.
const entry=window.deltaInitialHome
const hydrate=!!entry?.valid()
// A blocked/missing admission script never promotes inert server data into the app.
if(!entry&&document.documentElement.hasAttribute('data-home-ssr')){
  document.getElementById('delta-home-markup')?.remove()
  document.getElementById('delta-home-state')?.remove()
}
let interrupted=false
const rememberMaintenance=()=>{interrupted=true;entry?.reject()}
if(entry)window.addEventListener(maintenanceEvent,rememberMaintenance)
if(!hydrate)prepareEntryPolicy()
void refreshTheme()
const pinia=createPinia()
const app = (hydrate?createSSRApp(App):createApp(App)).use(pinia).use(router)
bindSessionGuard(useSession(pinia).guardRequest)
router.afterEach(closeChoice)
router.afterEach(to=>{if(to.name!=='home')discard()})
void router.isReady().then(async() => {
  if(hydrate&&entry?.valid())await loadHomeView()
  if(interrupted||entry?.maintenance()){
    await router.replace({name:'maintenance'})
    if(router.currentRoute.value.name!=='maintenance')throw Error('Maintenance route unavailable')
  }
  if(hydrate){
    const initial=router.currentRoute.value.name==='home'&&entry?.claim()
    if(initial)app.provide(initialHomeKey,singleHome(initial))
    else {entry?.reject();prepareEntryPolicy();document.getElementById('app')?.replaceChildren()}
  }
  window.removeEventListener(maintenanceEvent,rememberMaintenance)
  app.mount('#app')
  const offDrag = installCenterDrag('header','dialog[data-presentation=center]:modal:not(.entry-panel)',
    '.notice-close,.ui-overlay-foot button[type=button]:first-child:not(.primary)')
  const offReveal = installListScrollReveal('#app')
  if (import.meta.hot) import.meta.hot.dispose(() => { offDrag(); offReveal() })
  entry?.mounted()
  finishEntryPolicy(true)
}).catch((error: unknown) => {
  window.removeEventListener(maintenanceEvent,rememberMaintenance)
  entry?.reject()
  finishEntryPolicy(false);discard()
  // Initial route chunk failed: stay on this URL. Never replay login, payment or form actions.
  console.error('Initial page unavailable:', error instanceof Error ? error.name : 'NavigationError')
  const pending = document.getElementById('boot-pending'), failure = document.getElementById('boot-error')
  if (pending) pending.hidden = true
  if (failure) failure.hidden = false
  const retry = document.getElementById('boot-retry')
  retry?.addEventListener('click', () => location.reload(), { once: true })
  retry?.focus()
})
