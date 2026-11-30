const historyKey=()=>'delta-h5:search-history:'+location.host
export function loadHistory():string[]{
  try{const v=JSON.parse(localStorage.getItem(historyKey())||'[]');return Array.isArray(v)?v.filter((x):x is string=>typeof x==='string'&&!!x.trim()).slice(0,6):[]}catch{return []}
}
export function saveTerm(term:string){
  const q=term.trim().slice(0,50)
  if(!q)return
  const next=[q,...loadHistory().filter(x=>x!==q)].slice(0,6)
  try{localStorage.setItem(historyKey(),JSON.stringify(next))}catch{}
}
export function clearHistory(){
  try{localStorage.removeItem(historyKey())}catch{}
}
