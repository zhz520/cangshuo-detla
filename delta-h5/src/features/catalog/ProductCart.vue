<script setup lang="ts">
import { computed,ref,watch } from 'vue'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import { getProfile } from '../account/api'
import UiIcon from '../../shared/UiIcon.vue'
import { cartKey,useCart,type CartLine } from './cart'
const props=defineProps<{line:CartLine;addable:boolean;checkoutEnabled:boolean}>()
const session=useSession(),cart=useCart(),dialog=ref<HTMLDialogElement>(),opened=ref(false),hint=ref('')
// A private cart is read only after the server has identified the signed-in user.
const owner=useScopedResource(()=>opened.value?session.tokens.user:'',s=>getProfile(session.tokens.user,s))
watch([()=>session.tokens.user,()=>owner.data.value?.id],([token,id])=>{
  cart.activate(token?(id&&/^[1-9]\d{0,18}$/.test(String(id))?String(id):''):'guest');hint.value=''
},{immediate:true,flush:'sync'})
const exists=computed(()=>cart.rows.some(x=>cartKey(x)===cartKey(props.line)))
const ready=computed(()=>!owner.pending.value&&(!session.tokens.user||!!cart.scope))
const canAdd=computed(()=>ready.value&&props.addable&&!exists.value&&cart.rows.length<50)
function open(event:MouseEvent){
  const el=dialog.value
  if(!el||el.open)return
  opened.value=true;hint.value=''
  if(event.currentTarget instanceof HTMLElement)event.currentTarget.focus({preventScroll:true})
  el.showModal()
}
function add(){
  if(dialog.value?.open&&canAdd.value&&cart.add(props.line))hint.value='已加入购物车'
}
</script>
<template>
  <button class="cart-button" type="button" aria-label="购物车" aria-haspopup="dialog" @click="open"><UiIcon name="cart"/><span>购物车</span><b v-if="cart.rows.length">{{cart.rows.length}}</b></button>
  <dialog ref="dialog" aria-labelledby="cart-title" class="cart-sheet ui-overlay-frame" data-presentation="sheet">
    <header class="heading ui-overlay-head">
      <h2 id="cart-title" class="ui-overlay-title">购物车</h2>
      <button type="button" class="button ui-overlay-close" aria-label="关闭" autofocus @click="dialog?.close()"><UiIcon name="ui-close"/></button>
    </header>
    <div class="ui-overlay-body">
      <p v-if="owner.pending.value" role="status">正在读取购物车…</p>
      <button v-else-if="!ready" type="button" class="button" @click="owner.reload">重试读取购物车</button>
      <template v-else>
        <p v-if="!cart.rows.length" class="empty">购物车还是空的</p>
        <div v-for="row in cart.rows" :key="cartKey(row)" class="cart-line">
          <div><strong>{{row.title}}</strong><small v-if="row.spec">{{row.spec}}</small></div>
          <button type="button" class="button" @click="cart.remove(cartKey(row))">移除</button>
          <RouterLink v-if="checkoutEnabled" class="button primary" :to="{name:'checkout',params:{id:row.product},query:{...(row.sku?{sku:row.sku}:{}),...(row.player?{player:row.player}:{}),cart:'1'}}" @click="dialog?.close()">去结算</RouterLink>
          <button v-else type="button" class="button" disabled>购买已暂停</button>
        </div>
        <small v-if="cart.rows.length>=50">购物车最多保存 50 项</small><p v-if="hint" role="status">{{hint}}</p>
      </template>
    </div>
    <footer v-if="ready" class="ui-overlay-foot">
      <button type="button" class="button primary add" :disabled="!canAdd" @click="add">{{exists?'已加入购物车':!addable?'当前不可加入':'加入当前商品'}}</button>
    </footer>
  </dialog>
</template>

<style scoped>
.cart-button { display: grid; place-items: center; position: relative; background: none; border: 0; color: var(--text); font-size: .75rem; min-width: 48px; min-height: 44px; }
.cart-button b { position: absolute; inset: 0 0 auto auto; color: var(--on-accent); background: var(--accent); padding-inline: var(--ui-space-1); border-radius: var(--ui-radius-pill); }
.cart-sheet .empty, .cart-sheet [role=status] { padding-block: var(--ui-space-4); }
.cart-line { display: grid; grid-template-columns: minmax(0,1fr) auto auto; gap: var(--ui-space-2); align-items: center; padding-block: var(--ui-space-3); border-bottom: 1px solid var(--line); }
.cart-line div { min-width: 0; overflow-wrap: anywhere; }
.cart-line small { display: block; color: var(--muted); }
.cart-line .button { padding-inline: var(--ui-space-2); font-size: .8125rem; }
.add { inline-size:100%; }
@media (max-width:380px) {
  .cart-line { grid-template-columns:repeat(2,minmax(0,1fr)); }
  .cart-line > div { grid-column:1/-1; }
}
</style>
