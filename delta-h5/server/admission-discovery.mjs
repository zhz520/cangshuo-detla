// Local pilot; static CSR and non-home documents never enter this transform.
// Restrict to a known generated *head*, never parse or interpolate merchant values.
const css=/<link rel="stylesheet" (?:crossorigin href="\/assets\/[\w.-]+\.css"|href="\/assets\/[\w.-]+\.css" crossorigin)>/g
const pre='<link rel="preload" as="script" href="/ssr-home-admit.js" fetchpriority="high">'
export function prioritizeAdmission(html){
 const end=html.indexOf('</head>');if(end<0)return html
 const h=html.slice(0,end),body=html.slice(end)
 if(!/<html lang="zh-CN" data-home-ssr(?: data-site-font="[a-z-]+")?>/.test(h)||!body.includes('<script src="/ssr-home-admit.js"></script>')||h.includes(pre))return html
 const styles=h.match(css),start=h.indexOf('<script ')
 if(!styles?.length||start<0||h.slice(0,start).includes('<link ')||h.match(/<link rel="stylesheet"/g)?.length!==styles.length)return html
 const before=h.slice(0,start),rest=h.slice(start).replace(css,'')
 return before+pre+'\n'+styles.join('\n')+'\n'+rest+body
}
