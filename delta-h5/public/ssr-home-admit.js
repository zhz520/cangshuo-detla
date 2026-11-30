// Parser-blocking, same-origin, no network or auth reads beyond the presence of a local role.
// Until this veto succeeds, all tenant markup is in inert template content.
;(()=>{
  const tpl=document.getElementById('delta-home-markup'),state=document.getElementById('delta-home-state'),host=document.getElementById('app')
  if(!(tpl instanceof HTMLTemplateElement)||!state||!host)return
  let payload
  try{payload=JSON.parse(state.textContent)}catch{}finally{state.remove();tpl.remove()}
  function eligible(){
    if(location.pathname!=='/'||location.search||location.hash||document.hidden||history.state?.homeGroup||history.state?.homeSort&&history.state.homeSort!=='sort')return false
    try{return ['user','player','cs','guest'].every(r=>!(r==='guest'?sessionStorage:localStorage).getItem('delta-h5:session:'+location.host+':'+r))}catch{return false}
  }
  if(!eligible()||payload?.site?.age_confirmation_enabled!=='false')return
  const original=document.createDocumentFragment(),ctl=new AbortController(),opts={signal:ctl.signal}
  let active=true,claimed=false,maintenance=false
  function reject(){
    if(!active&&!claimed)return
    active=false;claimed=false;payload=undefined;ctl.abort();delete host.dataset.ssrShowing;host.replaceChildren(original)
  }
  const valid=()=>active&&eligible()
  const controls=[...tpl.content.querySelectorAll('button,input,form,textarea,select')].filter(el=>!el.inert)
  for(const el of controls)el.inert=true
  original.append(...host.childNodes);host.dataset.ssrShowing='';host.replaceChildren(tpl.content)
  window.deltaInitialHome={valid,reject,maintenance:()=>maintenance,
    claim(){if(!valid()){reject();return}active=false;claimed=true;ctl.abort();for(const el of controls)el.inert=false;const v=payload;payload=undefined;return v},
    mounted(){claimed=false;original.replaceChildren();delete host.dataset.ssrShowing;delete window.deltaInitialHome}}
  for(const name of ['pagehide','hashchange','popstate','storage'])window.addEventListener(name,reject,opts)
  document.addEventListener('visibilitychange',reject,opts)
  window.addEventListener('delta:maintenance-required',()=>{maintenance=true;reject()},opts)
  document.addEventListener('click',e=>{if(!valid()){e.preventDefault();e.stopImmediatePropagation();reject()}},{...opts,capture:true})
  // A browser restoring this document must not revive the previous visit's prices.
  let parkedHome=false
  window.addEventListener('pagehide',e=>{
    parkedHome=e.persisted&&location.pathname==='/'&&!location.search&&!location.hash
    if(parkedHome)host.hidden=true
  })
  window.addEventListener('pageshow',e=>{if(e.persisted&&parkedHome){parkedHome=false;location.reload()}})
})()
