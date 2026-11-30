import type { PublicPlayerVO } from '../../../../contracts/api-types'

// The public directory and a direct profile URL must present the same server-owned eligibility.
export const canBookPlayer=(player:Pick<PublicPlayerVO,'canOrder'|'isOnline'>|undefined, purchase?:string)=>
  purchase==='true' && player?.canOrder===true && Number(player.isOnline)===1
