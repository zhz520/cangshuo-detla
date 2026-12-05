<script setup lang="ts">
import VerifiedPlayerBadge from '../../../../contracts/VerifiedPlayerBadge.vue'
import { choice as vChoice } from "../../shared/choice"
import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError, positiveId } from '../../integrations/http'
import { displayPrice } from '../../shared/displayPrice'
import { useSession } from '../../integrations/session'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import { getPlayer } from '../catalog/api'
import { getSkus,type SkuCatalog } from '../catalog/sku'
import OrderNotice from '../catalog/OrderNotice.vue'
import OrderQuantity from '../catalog/OrderQuantity.vue'
import { inQuantityRange,purchaseNotice,quantityBounds,sameNotice,useStagedNotice,type PurchaseRules } from '../catalog/purchaseRules'
import { getOrder } from './api'
import { useScopedResource } from '../../shared/useScopedResource'
import { getProfile } from '../account/api'
import { cartKey,useCart } from '../catalog/cart'
import PriceBreakdown from './PriceBreakdown.vue'
import PlayerPicker from './PlayerPicker.vue'
import CustomerServiceButton from '../chat/CustomerServiceButton.vue'
import { paymentChannel } from './payment'
import { createGuest,validGuest } from './guest'
import { identity as fetchIdentity, type IdentityStatus } from '../account/identity'
import {
  contactURL, createOrder, fieldOptions, getCheckoutCoupons, getCheckoutProduct, getFormFields,
  getPurchasePolicy, getQuote, money, hydrateForm,getCheckoutLevels,getSavedForms,saveForm,type Coupon, type FormField, type PurchasePolicy, type Quote,type PlayerLevel,type SelectablePlayer,type PlayerSelection,type SavedForm,
} from './checkout'

const route = useRoute(), router = useRouter(), session = useSession()
const cart=useCart()
// A named-player booking must never turn into guest checkout or platform dispatch.
const booking=computed(()=>entryName==='checkout' && Object.hasOwn(route.query,'player'))
const entryName=route.name, repeat=entryName==='checkout-repeat'
const requestedFlash=computed(()=>entryName==='checkout' && Object.hasOwn(route.query,'flash'))
const flashIntent=ref('')
const flashExpired=ref(false)
let flashTimer: ReturnType<typeof setTimeout> | undefined
let flashDeadline=0
function setQuote(result?: Quote) {
  clearTimeout(flashTimer)
  flashDeadline=0
  flashExpired.value=false
  quote.value=result
  if (result?.flashSale && result.flashEndsAtMs !== undefined && result.serverNow !== undefined) {
    const remaining=result.flashEndsAtMs-result.serverNow
    flashDeadline=performance.now()+remaining
    const advance=()=>{
      const wait=flashDeadline-performance.now()
      if(wait<=0)flashExpired.value=true
      else flashTimer=setTimeout(advance,Math.min(wait,2_147_483_647))
    }
    advance()
  }
}
const cartOwner=useScopedResource(()=>route.name===entryName&&route.query.cart==='1'?session.tokens.user:'',s=>getProfile(session.tokens.user,s))
const entryId=computed(()=>route.name===entryName?String(route.params.id):'')
const id=ref(''), spec=ref(''), category=ref('')
const skuCatalog=shallowRef<SkuCatalog>(),skuId=ref('')
const productRules=shallowRef<PurchaseRules>()
const quantity=ref(1)
const selectedSku=computed(()=>skuCatalog.value?.items.find(row=>String(row.id)===skuId.value))
const validSku=computed(()=>!!skuCatalog.value&&(!skuCatalog.value.required||Number(selectedSku.value?.stock)>0))
const bounds=computed(()=>quantityBounds(productRules.value,selectedSku.value?.stock))
const validQuantity=computed(()=>inQuantityRange(quantity.value,bounds.value))
const notice=computed(()=>purchaseNotice(productRules.value))
const acceptedNotice=shallowRef<ReturnType<typeof purchaseNotice>>()
const noticeOpen=ref(false)
const needsNotice=computed(()=>!!notice.value&&!sameNotice(acceptedNotice.value,notice.value))
function acceptNotice() {
  if (!noticeOpen.value || !notice.value?.revision) return
  acceptedNotice.value=notice.value;noticeOpen.value=false
  void refreshQuote()
}
const levels=shallowRef<PlayerLevel[]>([]), choice=ref(''), picked=shallowRef<SelectablePlayer>()
const picker=ref(false), selectionHint=ref('')
const saved=shallowRef<SavedForm[]>([]), savedId=ref(''), saveName=ref(''), saveBusy=ref(false), saveFeedback=ref('')
const selection=computed<PlayerSelection>(()=>choice.value.startsWith('level:')?{playerLevelId:choice.value.slice(6)}
  :choice.value==='player' && picked.value?{designatedPlayerId:positiveId(picked.value.id)}:{})
const quoteKey=computed(()=>JSON.stringify([id.value,couponId.value,selection.value,skuId.value,quantity.value]))
const formValues=()=>Object.fromEntries(fields.value.map(field=>[field.fieldLabel,(values.value[String(field.id)]??'').trim()]))
const config = shallowRef<PurchasePolicy>(), fields = shallowRef<FormField[]>([])
const values = ref<Record<string, string>>(Object.create(null))
const quote = shallowRef<Quote>(), couponOptions = shallowRef<Coupon[]>([]), couponId = ref('')
const pending = ref(false), quoting = ref(false), submitting = ref(false), uncertain = ref(false)
const error = ref(''), quoteError = ref(''), submitFeedback = ref('')
let boot: AbortController | undefined
let quotingJob: AbortController | undefined
const allowed = computed(() => config.value?.order_purchase_enabled === 'true')
const contactOnly = computed(() => config.value?.order_contact_purchase_enabled === 'true')
const external = computed(() => contactURL(config.value))
const identityMode = computed(() => String(config.value?.identity_prompt_mode || 'OFF').toUpperCase())
const identityState = shallowRef<IdentityStatus>()
const identityBlocked = computed(() => {
  if (identityMode.value !== 'REQUIRED' || !session.tokens.user) return false
  if (!identityState.value) return true
  return !!identityState.value.available && identityState.value.status !== 'APPROVED'
})
const identityReminder = computed(() =>
  identityMode.value === 'REMIND' && !!identityState.value?.available && identityState.value.status !== 'APPROVED'
)
const couponRedeemEnabled = computed(() => config.value?.coupon_redeem_enabled !== 'false')
const quotedAmount = computed(() => quote.value && !flashExpired.value ? money(quote.value.amount) : '')
const guest=ref({phone:'',lookupCode:''}), consent=ref(false)
const guestAllowed=computed(()=>!!config.value && config.value.order_guest_checkout_enabled==='true' && identityMode.value!=='REQUIRED' && !!paymentChannel(config.value,navigator.userAgent))

async function load() {
  boot?.abort(); quotingJob?.abort()
  const token = session.tokens.user, entry=entryId.value
  id.value='';spec.value='';category.value='';skuId.value='';skuCatalog.value=undefined;selectedReset()
  productRules.value=undefined;acceptedNotice.value=undefined;noticeOpen.value=false;quantity.value=1
  config.value = undefined; identityState.value = undefined; fields.value = []; values.value = Object.create(null)
  couponOptions.value = []; couponId.value = ''; setQuote(); quoteError.value = ''; flashIntent.value=''
  pending.value = false; quoting.value = false; error.value = ''
  if(!entry || (repeat&&!token))return
  const job = boot = new AbortController(), signal = job.signal
  pending.value = true
  try {
    const policy = await getPurchasePolicy(signal)
    if (signal.aborted) return
    config.value = policy
    const mode = String(policy.identity_prompt_mode || 'OFF').toUpperCase()
    if (signal.aborted || !allowed.value || (!token&&(booking.value||requestedFlash.value||!guestAllowed.value))) return
    if (requestedFlash.value) {
      if (typeof route.query.flash !== 'string') throw new Error('秒杀活动无效，请返回商品页')
      flashIntent.value=positiveId(route.query.flash)
    }
    if (token && ['REMIND', 'REQUIRED'].includes(mode)) {
      try {
        identityState.value = await fetchIdentity(token, signal)
      } catch (err) {
        if (signal.aborted) return
        if (mode === 'REQUIRED') throw err
      }
      if (signal.aborted) return
      if (mode === 'REQUIRED' && identityState.value?.available && identityState.value.status !== 'APPROVED') return
    }
    const original=repeat?await getOrder(entry,token,signal):undefined
    const productId=positiveId(repeat?String(original?.productId ?? ''):entry)
    const redeemCoupons = policy.coupon_redeem_enabled !== 'false'
    const [product,coupons,options,catalog]=await Promise.all([
      getCheckoutProduct(productId,signal),token&&redeemCoupons?getCheckoutCoupons(token,signal):Promise.resolve([]),
      token?getCheckoutLevels(signal).catch(()=>[]):Promise.resolve([]),getSkus(productId,signal)])
    const [form,forms]=product.categoryId?await Promise.all([getFormFields(product.categoryId,signal),
      token?getSavedForms(product.categoryId,token,signal).catch(()=>[]):Promise.resolve([])]):[[],[]]
    if(signal.aborted)return
    id.value=productId;category.value=product.categoryId?positiveId(product.categoryId):''
    productRules.value=product;skuCatalog.value=catalog
    if(!repeat && catalog.required && typeof route.query.sku==='string'
      && catalog.items.some(row=>String(row.id)===route.query.sku&&Number(row.stock)>0))skuId.value=route.query.sku
    const initialQty=typeof route.query.qty==='string' && /^[1-9]\d{0,9}$/.test(route.query.qty) ? Number(route.query.qty) : bounds.value.min
    quantity.value=!repeat && !flashIntent.value && inQuantityRange(initialQty,bounds.value)?initialQty:bounds.value.min
    if(useStagedNotice(route.fullPath,token,notice.value))acceptedNotice.value=notice.value
    levels.value=Array.isArray(options)?options.filter(row=>row.name&&/^[1-9]\d{0,9}$/.test(String(row.id))):[]; saved.value=Array.isArray(forms)?forms:[]
    spec.value=repeat?(original?.specInfo??'').slice(0,2000):typeof route.query.spec==='string'?route.query.spec.slice(0,2000):''
    const candidate=repeat?original?.designatedPlayerId:route.query.player
    if(booking.value && (typeof candidate!=='string'||!/^[1-9]\d{0,18}$/.test(candidate)))throw new Error('指定打手无效，请返回打手主页重新预约')
    if(token && /^[1-9]\d{0,18}$/.test(String(candidate??''))){
      const player=await getPlayer(String(candidate),signal).catch(err=>{if(booking.value)throw err;return null})
      if(signal.aborted)return
      if(player?.canOrder===true && player.isOnline!==0 && String(player.id)===String(candidate)){picked.value={id:String(candidate),nickname:player.nickname};choice.value='player'}
      else if(booking.value)throw new Error(player?.orderUnavailableReason || '指定打手暂不可接单，请返回打手主页重新预约')
      else selectionHint.value='原选打手暂不可用，请重新选择。'
    }else if(original?.requestedPlayerLevelId){
      if(levels.value.some(item=>String(item.id)===String(original.requestedPlayerLevelId)))choice.value='level:'+original.requestedPlayerLevelId
      else selectionHint.value='原选打手等级已不可用，请重新选择派单方式。'
    }
    if (signal.aborted) return
    if (form.length > 50 || new Set(form.map(f => f.fieldLabel)).size !== form.length
      || form.some(f => !f.fieldLabel || f.fieldLabel.length > 64 || !['TEXT','TEXTAREA','SELECT'].includes(f.fieldType)
        || (f.fieldType === 'SELECT' && !!f.required && fieldOptions(f).length === 0)))
      throw new Error('商品下单字段配置不完整，请联系客服')
    fields.value = form; values.value=hydrateForm(form,original?.extraFields)
    couponOptions.value = coupons.filter(c => c.status === 'AVAILABLE' &&
      (!c.expires_at || Date.parse(c.expires_at.replace(' ', 'T')) > Date.now()))
    if(needsNotice.value)noticeOpen.value=true
    else await refreshQuote()
  } catch (err) {
    if (!signal.aborted) error.value = err instanceof Error ? err.message : '下单资料加载失败'
  } finally {
    if (!signal.aborted) pending.value = false
  }
}
function selectedReset(){
  levels.value=[];choice.value='';picked.value=undefined;picker.value=false;selectionHint.value=''
  saved.value=[];savedId.value='';saveName.value='';saveBusy.value=false;saveFeedback.value=''
}
function selectPlayer(player:SelectablePlayer){
  picked.value=player;choice.value='player';picker.value=false;selectionHint.value=''
}
function applySaved(){
  values.value=hydrateForm(fields.value,saved.value.find(item=>String(item.id)===savedId.value)?.savedFields)
}
async function saveCurrent(){
  if(!category.value||!session.tokens.user||!saveName.value.trim()||saveBusy.value)return
  const signal=boot!.signal,token=session.tokens.user
  const values=formValues()
  if(!Object.values(values).some(Boolean)){saveFeedback.value='请先填写下单信息';return}
  if(Object.keys(values).length>30){saveFeedback.value='超过 30 个字段，不能保存为常用资料';return}
  saveBusy.value=true;saveFeedback.value=''
  try{
    await saveForm(category.value,saveName.value.trim(),values,token,signal)
    if(signal.aborted)return
    saveName.value='';saveFeedback.value='资料已保存'
    const result=await getSavedForms(category.value,token,signal)
    if(!signal.aborted)saved.value=result
  }catch(err){if(!signal.aborted)saveFeedback.value=err instanceof Error?err.message:'保存结果未确认'}
  finally{if(!signal.aborted)saveBusy.value=false}
}
// 报价必须与当前商品、规格、数量和选人一致；已选秒杀不能静默切换活动或退回普通价。
function verifyQuote(result:Quote,productId:string,selected:PlayerSelection,chosenSku:string,requestedQty:number){
  const activity=result.flashSale ? positiveId(result.flashActivityId ?? '') : ''
  if ((flashIntent.value && activity!==flashIntent.value) ||
      (activity && (!Number.isFinite(result.flashEndsAtMs) || !Number.isFinite(result.serverNow) ||
        result.flashEndsAtMs!<=result.serverNow!)))
    throw new Error('秒杀活动已变化或结束，请返回商品页')
  if(String(result.productId)!==productId || money(result.amount)==='0.00' ||
     (result.quantity??1)!==requestedQty || String(result.skuId??'')!==chosenSku ||
     String(result.designatedPlayerId??'')!==(selected.designatedPlayerId??'') ||
     String(result.playerLevelId??'')!==(selected.playerLevelId??'')) throw new Error('未取得匹配当前选择的有效报价')
  if (activity) flashIntent.value=activity
}
async function refreshQuote() {
  quotingJob?.abort()
  const signal = (quotingJob = new AbortController()).signal
  const token = session.tokens.user, productId = id.value, selected=selection.value,key=quoteKey.value,chosenSku=skuId.value,requestedQty=quantity.value
  quoteError.value='';setQuote();quoting.value=false
  if(!productId||!validSku.value||!validQuantity.value||needsNotice.value||(booking.value && selected.designatedPlayerId!==route.query.player))return
  quoting.value=true
  try {
    const result=await getQuote(productId,couponId.value,token,signal,selected,chosenSku,requestedQty)
    if(signal.aborted || key!==quoteKey.value)return
    verifyQuote(result,productId,selected,chosenSku,requestedQty)
    setQuote(result)
  } catch (err) {
    if (!signal.aborted) quoteError.value = err instanceof Error ? err.message : '价格暂不可用'
  } finally {
    if (!signal.aborted) quoting.value = false
  }
}
// 提交前回读商品规则和报价；请求可能已送达但结果未确认时，先核对订单，不盲目重发。
async function submit() {
  const token = session.tokens.user, productId = id.value, amount = quotedAmount.value, acceptedFlash=flashIntent.value
  if (flashExpired.value || (flashDeadline && performance.now()>=flashDeadline) || (!token&&(booking.value||flashIntent.value||!guestAllowed.value)) || !productId || !allowed.value || !amount || !validSku.value || !validQuantity.value || needsNotice.value || pending.value || quoting.value || submitting.value || uncertain.value || error.value) return
  const proof={phone:guest.value.phone.trim(),lookupCode:guest.value.lookupCode.trim()}
  if(!token&&(!validGuest(proof)||!consent.value)){submitFeedback.value='请填写手机号和查单码，并同意用户协议及隐私政策';return}
  const extraFields=formValues()
  if (fields.value.some(field => field.required && !extraFields[field.fieldLabel])) {
    submitFeedback.value = '请完整填写必填项'; return
  }
  submitting.value = true; submitFeedback.value = ''
  let sent = false
  const run=boot,requestRevision=acceptedNotice.value?.revision,checkoutPath=route.fullPath
  try {
    const chosenCoupon=couponId.value, selected=selection.value, key=quoteKey.value, signal=boot!.signal,chosenSku=skuId.value,requestedQty=quantity.value
    if(booking.value && (!selected.designatedPlayerId||selected.designatedPlayerId!==route.query.player))return
    const freshRules=await getCheckoutProduct(productId,signal)
    if(signal.aborted || token!==session.tokens.user || key!==quoteKey.value)return
    productRules.value=freshRules
    if(needsNotice.value){acceptedNotice.value=undefined;setQuote();noticeOpen.value=true;return}
    if(!validQuantity.value || quantity.value!==requestedQty){
      setQuote();submitFeedback.value='购买数量规则已变化，请核对后重试。';await refreshQuote();return
    }
    const current=await getQuote(productId,chosenCoupon,token,signal,selected,chosenSku,requestedQty)
    if(signal.aborted || token!==session.tokens.user || key!==quoteKey.value || route.fullPath!==checkoutPath)return
    try{verifyQuote(current,productId,selected,chosenSku,requestedQty)}
    catch(err){setQuote();throw err}
    const freshAmount=money(current.amount)
    setQuote(current)
    if (freshAmount !== amount || flashIntent.value !== acceptedFlash) {
      submitFeedback.value = '价格已变化，请核对新金额后重新提交'; return
    }
    // Capture the cart owner and line before the write; never resolve them from the next route/session.
    const owner=token?String(cartOwner.data.value?.id??''):'guest'
    const source={product:productId,sku:route.query.sku??'',player:route.query.player??''}
    const removeCart=route.query.cart==='1' && (owner==='guest'||/^[1-9]\d{0,18}$/.test(owner))
      && source.sku===chosenSku && source.player===(selected.designatedPlayerId||'')
      ? cart.removeOnConfirmation(owner,cartKey({product:productId,sku:chosenSku,player:selected.designatedPlayerId||''}),requestedQty)
      : undefined
    sent = true
    const body = { productId, amount, extraFields, quantity:requestedQty, noticeRevision:notice.value?requestRevision:undefined, ...selected, flashActivityId:flashIntent.value||undefined, couponId: chosenCoupon || undefined, skuId:chosenSku||undefined,specInfo:chosenSku?undefined:spec.value||undefined }
    let createdId:string
    if(token)createdId=positiveId((await createOrder(token,body)).id!)
    else{
      const result=await createGuest(proof,body)
      createdId=positiveId(result.orderId)
      if(!result.token)throw new Error('未取得游客支付凭据')
      if(!session.tokens.user && id.value===productId){session.setToken('guest',result.token);guest.value={phone:'',lookupCode:''};consent.value=false}
    }
    if (run!==boot || run?.signal.aborted || token!==session.tokens.user || route.fullPath!==checkoutPath) return
    removeCart?.()
    await router.replace({ name: 'order-payment', params: { id: createdId } })
  } catch (err) {
    if(run!==boot || run?.signal.aborted)return
    // Legacy amount rejection is a definite business failure even when the envelope says 500.
    const priceRejected=err instanceof ApiError && err.message==='价格已变化，请核对最新金额后重新提交'
    uncertain.value = sent && !priceRejected && (!(err instanceof ApiError) || err.code === 0 || err.code >= 500)
    submitFeedback.value = uncertain.value ? '未能确认是否下单成功，请先到我的订单核对，不要重复提交。' :
      err instanceof Error ? err.message : '下单失败'
    if (sent && !uncertain.value) {
      try {
        const fresh=await getCheckoutProduct(productId,run!.signal)
        if(run!==boot || run?.signal.aborted)return
        productRules.value=fresh
        if(needsNotice.value){acceptedNotice.value=undefined;setQuote();noticeOpen.value=true;return}
        await refreshQuote()
      } catch { setQuote();quoteError.value='请重新读取价格与下单规则' }
    }
  } finally { submitting.value = false }
}

watch([entryId,()=>route.query.player,()=>route.query.spec,()=>route.query.sku,()=>route.query.flash,()=>route.query.qty,()=>session.tokens.user],load,{immediate:true,flush:'sync'})
watch(bounds,({min,max})=>{quantity.value=max<min?min:Math.max(min,Math.min(max,quantity.value))},{flush:'sync'})
watch(quoteKey,()=>{if(id.value && allowed.value && !pending.value)void refreshQuote()},{flush:'post'})
onScopeDispose(() => { clearTimeout(flashTimer); boot?.abort(); quotingJob?.abort();guest.value={phone:'',lookupCode:''};consent.value=false })
</script>

<template>
  <RouterLink v-if="repeat&&!session.tokens.user" class="button primary" :to="{name:'login',query:{redirect:route.fullPath}}">登录后再次下单</RouterLink>
  <LoadFeedback :pending="pending" :error="error" @retry="load" />
  <template v-if="!pending && !error && config">
    <section v-if="!allowed" class="card stack">
      <h2>{{ contactOnly ? '仅联系客服购买' : '购买已暂停' }}</h2>
      <a v-if="contactOnly && external" class="button" :href="external" rel="noreferrer">联系客服</a>
      <CustomerServiceButton v-else-if="contactOnly" :product-id="repeat ? undefined : entryId" />
    </section>
    <RouterLink v-else-if="!session.tokens.user && (booking || requestedFlash || flashIntent || !guestAllowed)" class="button primary" :to="{ name: 'login', query: { redirect: route.fullPath } }">{{ identityMode==='REQUIRED' && config.order_guest_checkout_enabled==='true' ? '请先登录并完成实名认证后下单' : '登录后下单' }}</RouterLink>
    <section v-else-if="identityBlocked" class="card stack" aria-label="实名认证要求">
      <h2>请先完成实名认证</h2>
      <p>{{ identityState?.status === 'PENDING' ? '您的实名资料正在审核中，审核通过后即可下单。' : '当前站点要求完成实名认证后方可下单。' }}</p>
      <RouterLink class="button primary" :to="{ name: 'identity' }">前往实名认证</RouterLink>
    </section>
    <form v-else class="stack ord-fields" @submit.prevent="submit">
      <section v-if="needsNotice" class="card stack" aria-label="待确认下单提示">
        <p>请先阅读并确认下单提示。</p>
        <button type="button" class="button" aria-haspopup="dialog" @click="noticeOpen=true">阅读下单提示</button>
        <RouterLink class="button" :to="{name:'product',params:{id},query:booking?{player:route.query.player}:{}}">返回服务详情</RouterLink>
      </section>
      <OrderNotice v-if="notice" :open="noticeOpen && needsNotice" :html="notice.html" :blocked="!notice.revision" @confirm="acceptNotice" @dismiss="noticeOpen=false" />
      <section v-if="identityReminder" class="card stack" aria-label="实名认证提醒">
        <p>建议完成实名认证，保障账号与交易安全。</p>
        <RouterLink class="button" :to="{ name: 'identity' }">去实名认证</RouterLink>
      </section>
      <LoadFeedback :pending="quoting" :error="quoteError" @retry="refreshQuote" />
      <section v-if="quote && !flashExpired" class="card stack quote-summary" aria-label="订单报价">
        <header class="checkout-hero">
          <div class="checkout-title-row">
            <h2>{{ quote.productName }}</h2>
            <span v-if="quote.skuName" class="checkout-chip">{{ quote.skuName }}</span>
            <span v-else-if="spec" class="checkout-chip">{{ spec }}</span>
          </div>
          <p class="checkout-price-row">应付金额 <strong class="price checkout-amount">¥{{ quotedAmount }}</strong></p>
          <p v-if="quote.unitPrice!=null" class="checkout-unit">当前单价：¥{{ displayPrice(quote.unitPrice) }} · {{ quantity }} 件</p>
        </header>
        <div v-if="!flashIntent && validSku" class="checkout-qty-inline">
          <OrderQuantity v-model="quantity" :bounds="bounds" :disabled="submitting || uncertain" />
        </div>
        <div class="checkout-breakdown">
          <PriceBreakdown :price="quote"/>
        </div>
      </section>
      <section v-else-if="!flashIntent && validSku" class="card"><OrderQuantity v-model="quantity" :bounds="bounds" :disabled="submitting || uncertain" /></section>
      <fieldset v-if="skuCatalog?.required" class="card stack checkout-card" :disabled="submitting||uncertain">
        <legend>商品规格</legend>
        <div v-if="skuCatalog.items.length" class="tier-pills" role="group" aria-label="快速选择规格档位">
          <button
            v-for="row in skuCatalog.items"
            :key="'tier-' + row.id"
            type="button"
            class="tier-pill"
            :class="{ active: skuId === String(row.id) }"
            :disabled="Number(row.stock) < bounds.min"
            :aria-pressed="skuId === String(row.id)"
            @click="skuId = String(row.id)"
          >
            <strong>{{ row.name }}</strong>
            <span>{{ row.currentPrice != null ? '¥' + row.currentPrice : Number(productRules?.priceHikeEnabled) === 1 ? '以报价为准' : '¥' + row.price }}</span>
            <small>{{ Number(row.stock) > 0 ? '余 ' + row.stock : '售罄' }}</small>
          </button>
        </div>
        <label v-if="skuCatalog.items.length" class="control sku-native-select">选择规格<select v-choice v-model="skuId" required>
          <option value="">请选择可售规格</option>
          <option v-for="row in skuCatalog.items" :key="row.id" :value="String(row.id)" :disabled="Number(row.stock)<bounds.min">{{ row.name }} · {{ row.currentPrice != null ? '¥'+row.currentPrice : Number(productRules?.priceHikeEnabled)===1 ? '以报价为准' : '¥'+row.price }} · {{ Number(row.stock)>0?'剩余 '+row.stock:'售罄' }}</option>
        </select></label>
        <p v-if="!skuCatalog.items.some(row=>Number(row.stock)>=bounds.min)">当前没有可售规格</p>
        <button v-if="quoteError" type="button" class="button" @click="load">重新读取规格和库存</button>
      </fieldset>
      <section v-if="booking && picked" class="card stack" aria-label="指定打手"><h2>指定打手</h2>
        <RouterLink :to="{name:'player',params:{id:picked.id}}">{{ picked.nickname || ('打手 '+picked.id) }}<VerifiedPlayerBadge/></RouterLink>
      </section>
      <fieldset v-else-if="session.tokens.user && !flashIntent" class="card stack" :disabled="submitting || uncertain">
        <legend>打手</legend>
        <label class="control">派单方式
          <select v-choice v-model="choice">
            <option value="">平台安排</option>
            <option v-for="item in levels" :key="item.id" :value="'level:'+item.id">{{ item.name }}{{ Number(item.priceIncreaseRate)>0?' · 加价 '+item.priceIncreaseRate+'%':'' }}</option>
            <option v-if="picked" value="player">{{ picked.nickname || '指定打手' }}</option>
          </select>
        </label>
        <button class="button" type="button" :aria-expanded="picker" @click="picker=!picker">{{ picker?'收起打手列表':'选择指定打手' }}</button>
        <PlayerPicker v-if="picker" :token="session.tokens.user" :disabled="submitting || uncertain" @select="selectPlayer" />
        <p v-if="selectionHint" role="status">{{ selectionHint }}</p>
      </fieldset>
      <label v-if="!flashIntent && couponRedeemEnabled && couponOptions.length" class="card control">优惠券
        <select v-choice v-model="couponId" :disabled="submitting || uncertain">
          <option value="">不使用优惠券</option>
          <option v-for="item in couponOptions" :key="item.id" :value="String(item.id)">{{ item.name }}</option>
        </select>
      </label>
      <fieldset v-if="fields.length" class="card stack" :disabled="submitting || uncertain">
        <legend>下单信息</legend>
        <label v-if="saved.length" class="control">已保存资料
          <select v-choice v-model="savedId" @change="applySaved"><option value="">手动填写</option>
            <option v-for="item in saved" :key="item.id" :value="String(item.id)">{{ item.label || '未命名' }}</option>
          </select>
        </label>
        <label v-for="field in fields" :key="field.id" class="control">
          {{ field.fieldLabel }}{{ field.required ? '（必填）' : '' }}
          <select v-choice v-if="field.fieldType === 'SELECT'" v-model="values[String(field.id)]" :required="!!field.required">
            <option value="">请选择</option>
            <option v-for="item in fieldOptions(field)" :key="item" :value="item">{{ item }}</option>
          </select>
          <textarea v-else-if="field.fieldType === 'TEXTAREA'" v-model="values[String(field.id)]" :required="!!field.required" :placeholder="field.placeholder" maxlength="500" rows="3"></textarea>
          <input v-else v-model="values[String(field.id)]" :required="!!field.required" :placeholder="field.placeholder" maxlength="500">
        </label>
        <template v-if="session.tokens.user && category">
          <div class="save-profile-bar">
            <label class="control save-profile-input">资料名称（可选）<input v-model.trim="saveName" maxlength="40" placeholder="例如：常用大区号"></label>
            <button type="button" class="button save-profile-btn" :disabled="saveBusy || !saveName" @click="saveCurrent">保存下单资料</button>
          </div>
          <p v-if="saveFeedback" role="status">{{ saveFeedback }}</p>
        </template>
      </fieldset>
      <fieldset v-if="!session.tokens.user" class="card stack" :disabled="submitting||uncertain">
        <legend>游客下单</legend>
        <label class="control">下单手机号<input v-model="guest.phone" type="tel" maxlength="11" autocomplete="off" required></label>
        <label class="control">查单码（6–12 位字母或数字）<input v-model="guest.lookupCode" type="password" maxlength="12" autocomplete="off" required></label>
        <p class="muted">请记住手机号和查单码，之后可以用来找回订单。</p>
        <label class="check"><input type="checkbox" v-model="consent" required>我同意用户协议和隐私政策</label>
        <nav class="cards" aria-label="协议"><RouterLink class="button" to="/legal/terms">用户协议</RouterLink><RouterLink class="button" to="/legal/privacy">隐私政策</RouterLink></nav>
        <nav class="cards"><RouterLink class="button" :to="{name:'guest-lookup'}">游客查单</RouterLink><RouterLink class="button" :to="{name:'login',query:{redirect:route.fullPath}}">已有账号，去登录</RouterLink></nav>
      </fieldset>
      <p v-if="flashExpired" role="status">秒杀活动已结束，请返回商品页。</p>
      <p v-else-if="submitFeedback" role="alert">{{ submitFeedback }}</p>
      <RouterLink v-if="uncertain" class="button" :to="{ name: session.tokens.user?'orders':'guest-lookup' }">查我的订单</RouterLink>
      <footer v-else class="card ord-actions checkout-submit">
        <span v-if="quote && !flashExpired">本次应付 <strong class="price">¥{{ quotedAmount }}</strong></span>
        <button type="submit" class="button primary" :disabled="!quote || flashExpired || !validSku || !validQuantity || needsNotice || submitting || quoting">{{ submitting ? '提交中…' : '提交订单' }}</button>
      </footer>
    </form>
  </template>
</template>
<style scoped>
fieldset {
  min-inline-size: 0;
  margin: 0;
  border: 1px solid color-mix(in srgb, var(--line) 78%, transparent);
}
fieldset legend {
  font-size: .95rem;
  font-weight: 700;
  color: var(--text);
  padding: 0;
  margin-block-end: 4px;
}
.quote-summary {
  gap: 0;
  padding: 0;
  background: var(--surface);
  border: 1px solid color-mix(in srgb, var(--accent) 18%, var(--line));
  border-radius: var(--ui-radius-lg);
  overflow: hidden;
  box-shadow: var(--theme-elevation, 0 6px 20px rgb(0 0 0 / .04));
}
.checkout-hero {
  display: grid;
  gap: 10px;
  padding: 18px 18px 16px;
  background: linear-gradient(135deg, var(--surface) 0%, color-mix(in srgb, var(--accent) 7%, var(--surface)) 100%);
  border-bottom: 1px solid color-mix(in srgb, var(--line) 75%, transparent);
}
.checkout-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 10px;
}
.checkout-title-row h2 {
  margin: 0;
  font-size: 1.05rem;
  font-weight: 750;
  color: var(--text);
  overflow-wrap: anywhere;
}
.checkout-chip {
  padding: 3px 10px;
  border-radius: var(--ui-radius-pill);
  font-size: .75rem;
  font-weight: 600;
  background: color-mix(in srgb, var(--accent) 11%, transparent);
  color: var(--accent);
}
.checkout-price-row {
  margin: 0;
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  font-size: .8125rem;
  color: var(--muted);
  font-weight: 550;
}
.checkout-amount {
  font-size: clamp(1.5rem, 6vw, 1.95rem);
  font-weight: 800;
  line-height: 1.1;
  letter-spacing: -.025em;
  color: var(--text);
  font-variant-numeric: tabular-nums;
}
.checkout-unit {
  margin: 0;
  font-size: .8rem;
  color: var(--muted);
  font-variant-numeric: tabular-nums;
}
.checkout-qty-inline {
  padding: 12px 18px;
  border-bottom: 1px solid color-mix(in srgb, var(--line) 70%, transparent);
}
.checkout-breakdown {
  padding: 10px 18px 14px;
}
.checkout-breakdown:empty { display: none; }
.tier-pills {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  gap: 8px;
}
.tier-pill {
  display: grid;
  gap: 2px;
  padding: 10px 12px;
  border-radius: var(--ui-radius-md);
  border: 1px solid color-mix(in srgb, var(--line) 85%, transparent);
  background: var(--ui-subtle);
  color: var(--text);
  text-align: start;
  cursor: pointer;
  transition: border-color 180ms ease, background-color 180ms ease, box-shadow 180ms ease;
}
.tier-pill strong { font-size: .85rem; font-weight: 650; line-height: 1.3; overflow-wrap: anywhere; }
.tier-pill span { font-size: .875rem; font-weight: 750; color: var(--accent); font-variant-numeric: tabular-nums; }
.tier-pill small { font-size: .72rem; color: var(--muted); }
.tier-pill.active {
  background: color-mix(in srgb, var(--accent) 9%, var(--surface));
  border-color: var(--accent);
  box-shadow: 0 0 0 1px color-mix(in srgb, var(--accent) 45%, transparent);
}
.tier-pill:disabled { opacity: .48; cursor: not-allowed; }
.sku-native-select { font-size: .8125rem; color: var(--muted); }
.save-profile-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 8px;
  padding-top: 6px;
  border-top: 1px dashed color-mix(in srgb, var(--line) 80%, transparent);
}
.save-profile-input { flex: 1 1 160px; }
.save-profile-btn {
  flex: none;
  min-height: 44px;
  padding-inline: 14px;
  border-radius: var(--ui-radius-pill);
  font-size: .82rem;
}
.checkout-submit {
  position: sticky;
  bottom: 0;
  z-index: 2;
  margin-inline: calc(-1 * var(--ui-gutter));
  padding: 12px var(--ui-gutter) calc(12px + env(safe-area-inset-bottom));
  border-radius: 0;
  border-top: 1px solid color-mix(in srgb, var(--line) 80%, transparent);
  background: color-mix(in srgb, var(--surface) 96%, transparent);
  backdrop-filter: blur(12px);
}
.checkout-submit > .button { flex: 1 1 7rem; min-height: 46px; border-radius: var(--ui-radius-pill); font-weight: 650; }
.checkout-submit .price { margin-inline-start: var(--ui-space-1); font-size: 1.15rem; font-weight: 800; }
</style>
<style src="./order-layout.css"></style>
