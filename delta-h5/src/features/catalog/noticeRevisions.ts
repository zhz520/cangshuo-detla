const shown=new Set<string>()
const key=()=> 'delta-h5:notice-seen:'+location.host
function saved():string[]{
  try{
    const previous=JSON.parse(localStorage.getItem(key())??'[]')
    return Array.isArray(previous)?previous.filter(x=>typeof x==='string'):[]
  }catch{return []}
}
export function notYetShown(revision:string,everyRefresh:boolean){
  return !shown.has(revision)&&(everyRefresh||!saved().includes(revision))
}
export function showed(revisions:string[]){revisions.forEach(revision=>shown.add(revision))}
export function acknowledge(revisions:string[]){
  try{localStorage.setItem(key(),JSON.stringify([...new Set([...saved(),...revisions])].slice(-100)))}catch{}
}
