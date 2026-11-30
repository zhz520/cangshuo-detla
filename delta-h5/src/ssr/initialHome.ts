import type {InjectionKey} from 'vue'
import type {PublicBootstrap} from '../../../contracts/api-types'
export type HomeSnapshot=Required<PublicBootstrap>
type Initial={takeGate:()=>boolean;take:()=>HomeSnapshot|undefined}
export const initialHomeKey:InjectionKey<Initial>=Symbol('request-scoped-public-home')
export function singleHome(value:HomeSnapshot):Initial{
  let pending:HomeSnapshot|undefined=value
  let gate=true
  return {takeGate(){const first=gate;gate=false;return first},take(){const here=pending;pending=undefined;return here}}
}
declare global {
  interface Window {deltaInitialHome?:{
    valid:()=>boolean;claim:()=>HomeSnapshot|undefined;reject:()=>void;maintenance:()=>boolean;mounted:()=>void
  }}
}
