/** Public profiles may return tags as a JSON string array or a punctuated list. */
export function playerLabels(raw?:string):string[]{
  if(!raw)return []
  let values:unknown[]
  try{
    const parsed:unknown=JSON.parse(raw)
    values=Array.isArray(parsed)?parsed:raw.split(/[,，、|]/)
  }catch{values=raw.split(/[,，、|]/)}
  return [...new Set(values.filter((v):v is string=>typeof v==='string').map(v=>v.trim()).filter(Boolean))]
}
