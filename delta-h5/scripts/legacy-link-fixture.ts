const parameters:Readonly<Record<string,string>>={
  '/pages/order/create':'productId',
  '/pages/order/pay':'orderId',
  '/pages/chat/room':'sessionId',
  '/pages-player/chat/room':'sessionId',
  '/pages-player/order/progress':'orderId',
  '/pages-player/invite/teammate':'orderId',
}
export function legacyExample(legacy:string,target:string,id:string){
  return legacy+(target.includes(':id')?'?'+(parameters[legacy]??'id')+'='+id:'')
}
