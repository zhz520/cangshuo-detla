import {createSSRApp} from 'vue'
import {renderToString,type SSRContext} from 'vue/server-renderer'
import {createPinia} from 'pinia'
import {createMemoryHistory} from 'vue-router'
import App from '../App.vue'
import {createAppRouter} from '../app/routes'
import {loadHomeView} from '../app/homeViewCode'
import {initialHomeKey,singleHome} from './initialHome'
import {projectHome} from './projectHome'
import {DEFAULT_SITE_TITLE,siteTitle} from '../app/siteTitle'
import {coreFontUrl,siteFont} from '../app/siteFont'
// Import route code, not router state, catalog data or HTML.
export const prepareRenderer = async ():Promise<void> => { await loadHomeView() }
function once(template:string,marker:string,text:string){
  if(template.split(marker).length!==2)throw Error('Incompatible SSR client template: '+marker)
  return template.replace(marker,()=>text)
}
const escapeTitle = (text:string) => text.replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;')
export async function renderHome({template,bootstrap,publicOrigin}:{template:string;bootstrap:unknown;publicOrigin?:string}):Promise<string>{
  const value=projectHome(bootstrap,publicOrigin)
  const router=createAppRouter(createMemoryHistory()), app=createSSRApp(App)
  app.use(createPinia()).use(router).provide(initialHomeKey,singleHome(value))
  await Promise.all([router.push('/'),loadHomeView()]);await router.isReady()
  const ctx:SSRContext={};let html=await renderToString(app,ctx)
  for(const [key,content] of Object.entries(ctx.teleports??{})){
    if(key!=='#store-header-actions')throw Error('Unexpected SSR teleport target')
    const slot='<div id="store-header-actions" class="header-actions">'
    html=once(html,slot,slot+content)
  }
  const deps=template.match(/data-home-deps="([^"]+)"/)?.[1]
  if(!deps)throw Error('SSR requires built client template')
  const css=deps.split(' ').filter(x=>/^\/assets\/[\w.-]+\.css$/.test(x))
  if(!css.some(x=>x.includes('/HomeView-')))throw Error('Missing real homepage styles')
  const json=JSON.stringify(value).replace(/[<>&\u2028\u2029]/g,c=>'\\u'+c.charCodeAt(0).toString(16).padStart(4,'0'))
  const font=siteFont(value.site.site_font_family), fontUrl=coreFontUrl(font)
  let doc=once(template,'<html lang="zh-CN">','<html lang="zh-CN" data-home-ssr data-site-font="'+font+'">')
  if(fontUrl) doc=once(doc,'</head>','<link rel="preload" as="font" type="font/woff2" crossorigin href="'+fontUrl+'"></head>')
  doc=doc.replace('<title>'+DEFAULT_SITE_TITLE+'</title>',()=>'<title>'+escapeTitle(siteTitle(value.site.site_name))+'</title>')
  doc=once(doc,'</head>',css.map(url=>'<link rel="stylesheet" href="'+url+'" crossorigin>').join('')+'</head>')
  doc=once(doc,'<!-- home-ssr-slot -->','<template id="delta-home-markup">'+html+'</template><script type="application/json" id="delta-home-state">'+json+'</script>')
  return once(doc,'<!-- home-ssr-admission -->','<script src="/ssr-home-admit.js"></script>')
}
