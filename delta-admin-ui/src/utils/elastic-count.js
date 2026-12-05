/** Enhance only explicitly marked count fields; Element Plus keeps the input and model. */
import { attachQuantity } from '../../../contracts/elastic-quantity'
const states = new WeakMap()
export const vElasticCount = {
  mounted(root) {
    const input=root.querySelector('input')
    if(!input)return
    const motion=attachQuantity(root,input,()=>input.value)
    let active=0,clicked=false,frame=0
    const side=e=>e.target.closest('.el-input-number__increase')?1:e.target.closest('.el-input-number__decrease')?-1:0
    const start=e=>{active=side(e);clicked=Boolean(active);if(active)motion.press(active);else motion.cancel()}
    const end=()=>{if(active)motion.release(active);active=0}
    const edit=()=>{clicked=false;motion.cancel()}
    const sync=()=>{cancelAnimationFrame(frame);frame=requestAnimationFrame(()=>motion.update(clicked))}
    const events=[['pointerdown',start],['pointerup',end],['pointerleave',end],['pointercancel',end],['keydown',edit],['input',edit]]
    events.forEach(([k,v])=>root.addEventListener(k,v))
    states.set(root,{sync,stop(){events.forEach(([k,v])=>root.removeEventListener(k,v));cancelAnimationFrame(frame);motion.dispose()}})
  },
  updated(root){states.get(root)?.sync()},
  beforeUnmount(root){states.get(root)?.stop();states.delete(root)},
}
