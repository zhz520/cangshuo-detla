export const orderTabs = [
  { key:'all', label:'全部', statuses:[] },
  { key:'pending', label:'待支付', statuses:['PENDING_PAYMENT'] },
  { key:'active', label:'进行中', statuses:['PAID','ASSIGNED','ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS'] },
  { key:'completed', label:'已完成', statuses:['COMPLETED','CONFIRMED','REVIEWED'] },
  { key:'aftersale', label:'售后', statuses:['DISPUTED','ARBITRATED','REFUNDED','CANCELLED'] },
] as const

export function orderTab(value: unknown) {
  return orderTabs.find(tab => tab.key === value) ?? orderTabs[0]
}

export function orderStatusLabel(value?: string) {
  const labels: Record<string,string> = {
    PENDING_PAYMENT:'待支付', PAID:'待接单', ASSIGNED:'已指派', ACCEPTED:'已接单',
    WAITING_TEAMMATE:'等待队友', IN_PROGRESS:'进行中', COMPLETED:'待确认', CONFIRMED:'已完成',
    REVIEWED:'已评价', DISPUTED:'售后处理中', ARBITRATED:'已仲裁', REFUNDED:'已退款', CANCELLED:'已取消',
  }
  return value && Object.hasOwn(labels,value) ? labels[value] : '状态待确认'
}

const repeatStatuses=['CANCELLED','REFUNDED','CONFIRMED','REVIEWED','ARBITRATED']
const chatStatuses=['ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS','COMPLETED','CONFIRMED']
export const canRepeatOrder=(status?:string)=>repeatStatuses.includes(status??'')
export const canContactPlayer=(status?:string,playerId?:number)=>!!playerId&&chatStatuses.includes(status??'')
