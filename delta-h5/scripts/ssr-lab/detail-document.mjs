// Build-time only. Discover compiled presentation files; never preload API data or other routes.
const view='src/features/catalog/ProductView.vue'
const safe=(file,ext)=>typeof file==='string' && new RegExp('^assets/[\\w.-]+\\.'+ext+'$').test(file)
export const isPlainDetailDocument=(method,path,dest)=>
  method==='GET' && dest==='document' && /^\/products\/[1-9]\d{0,18}$/.test(path)
export function detailDocument(template,manifest){
  const root=manifest[view]
  if(!root?.isDynamicEntry || root.src!==view || !safe(root.file,'js'))throw Error('Unknown detail view')
  if(template.split('</head>').length!==2 || template.includes('data-detail-preload'))throw Error('Ambiguous client template')
  const existing=new Set([...template.matchAll(/<(link|script)\b([^>]+)>/g)].flatMap(([,tag,attrs])=>{
    if(tag==='link' && !/rel="(?:stylesheet|modulepreload|preload)"/.test(attrs))return []
    const url=attrs.match(tag==='link'?/\bhref="\/(assets\/[^"]+)"/:/\bsrc="\/(assets\/[^"]+)"/)
    return url?[url[1]]:[]
  }))
  const files=[],seen=new Set(),visiting=new Set()
  function want(file,ext){
    if(!safe(file,ext))throw Error('Unexpected source in route dependency graph')
    if(!existing.has(file)){existing.add(file);files.push(file)}
  }
  function visit(key){
    if(seen.has(key)||visiting.has(key))return
    const chunk=manifest[key]
    if(!chunk || !Array.isArray(chunk.imports??[])||!Array.isArray(chunk.css??[]))throw Error('Missing chunk: '+key)
    visiting.add(key);want(chunk.file,'js')
    for(const file of chunk.css??[])want(file,'css')
    for(const dep of chunk.imports??[])visit(dep)
    visiting.delete(key);seen.add(key)
  }
  visit(view)
  // Just discover these resources. Do not execute the view before its route or apply CSS early.
  const head=files.map(f=>'<link data-detail-preload '+(f.endsWith('.css')?'rel="preload" as="style"':'rel="modulepreload"')+' crossorigin href="/'+f+'">').join('\n')
  return {html:template.replace('</head>',()=>head+'\n</head>'),files}
}
