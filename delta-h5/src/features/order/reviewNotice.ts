// One navigation only. Never put customer credentials or a success assertion in a URL.
let notice:{id:string;token:string;expires:number}|undefined
export function markReviewed(id:string,token:string){notice={id,token,expires:Date.now()+15_000}}
export function takeReviewNotice(id:string,token:string){
  const value=notice;notice=undefined
  return !!token&&value?.id===id&&value.token===token&&value.expires>=Date.now()
}
