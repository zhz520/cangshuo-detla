const key='delta-h5:customer-referral'
const ttl=24*60*60*1000

export function validReferral(value:unknown){
  if(typeof value!=='string')return undefined
  const code=value.trim().toUpperCase()
  return /^[A-Z2-9]{8}$/.test(code)?code:undefined
}
export function rememberReferral(value:unknown){
  const code=validReferral(value)
  if(code)try{sessionStorage.setItem(key,JSON.stringify({code,expires:Date.now()+ttl}))}catch{}
  return code
}
export function currentReferral(){
  try{
    const row=JSON.parse(sessionStorage.getItem(key)??'null')
    if(Number.isFinite(row?.expires)&&row.expires>Date.now())return validReferral(row.code)
    clearReferral()
  }catch{}
}
export function clearReferral(){
  try{sessionStorage.removeItem(key)}catch{}
}
