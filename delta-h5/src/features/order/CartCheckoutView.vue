<script setup lang="ts">
import { computed, onScopeDispose, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError } from '../../integrations/http'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import LoadFeedback from '../../shared/LoadFeedback.vue'
import MediaImage from '../../shared/MediaImage.vue'
import AnimatedPrice from '../../shared/AnimatedPrice.vue'
import { choice as vChoice } from '../../shared/choice'
import { displayPrice } from '../../shared/displayPrice'
import { getProfile } from '../account/api'
import { cartKey, useCart, type CartLine } from '../catalog/cart'
import { purchaseNotice } from '../catalog/purchaseRules'
import { isRegionFieldLabel, loadRecentRegions, mergedRegionSuggestions, QUICK_TIME_SLOTS, rememberRegion } from './preferences'
import {
  createOrderBatch, fieldOptions, getBatchQuote, getCheckoutProduct, getFormFields, getPurchasePolicy, money,
  type BatchQuoteResult, type FormField, type PurchasePolicy,
} from './checkout'

const route = useRoute(), router = useRouter(), session = useSession(), cart = useCart()

const owner = useScopedResource(() => session.tokens.user, s => getProfile(session.tokens.user, s))
watch([() => session.tokens.user, () => owner.data.value?.id], ([token, uid]) => {
  cart.activate(token ? (uid && /^[1-9]\d{0,18}$/.test(String(uid)) ? String(uid) : '') : '')
}, { immediate: true, flush: 'sync' })

const items = computed(() => (cart.selectedRows.length ? cart.selectedRows : cart.rows))
const config = shallowRef<PurchasePolicy>()
const batchQuote = shallowRef<BatchQuoteResult>()
const quotedSignature = ref('')
const productMeta = ref<Record<string, { categoryId?: string; noticeRevision?: string; noticeHtml?: string; name?: string }>>(Object.create(null))
const categoryFields = ref<Record<string, FormField[]>>(Object.create(null))
const fieldValues = ref<Record<string, string>>(Object.create(null))
const noticeAccepted = ref(false)
const preferredTime = ref('')
const customTimeOpen = ref(false)
const remark = ref('')
const recentRegions = ref<string[]>(loadRecentRegions('user'))
const regionSuggestions = computed(() => mergedRegionSuggestions(recentRegions.value))

const pending = ref(false), quoting = ref(false), submitting = ref(false), uncertain = ref(false)
const error = ref(''), quoteError = ref(''), submitFeedback = ref('')
let boot: AbortController | undefined
let quoteJob: AbortController | undefined

const allowed = computed(() => config.value?.order_purchase_enabled === 'true')
const quoteSignature = computed(() => JSON.stringify(items.value.map(r => [r.product, r.sku, r.player, r.qty ?? 1, r.addons ?? []])))
const quoteFresh = computed(() => !!batchQuote.value && quotedSignature.value === quoteSignature.value)
const totalAmountText = computed(() => (batchQuote.value ? money(batchQuote.value.totalAmount) : ''))

const uniqueFields = computed(() => {
  const seen = new Set<string>()
  const list: FormField[] = []
  for (const catId of Object.keys(categoryFields.value)) {
    for (const f of categoryFields.value[catId] ?? []) {
      if (!seen.has(f.fieldLabel)) {
        seen.add(f.fieldLabel)
        list.push(f)
      }
    }
  }
  return list
})

const notices = computed(() =>
  items.value
    .map(row => ({ title: row.title, html: productMeta.value[row.product]?.noticeHtml, revision: productMeta.value[row.product]?.noticeRevision }))
    .filter((x): x is { title: string; html: string; revision: string } => Boolean(x.html && x.revision)),
)

function stepQty(row: CartLine, delta: number) {
  cart.setQty(cartKey(row), (row.qty ?? 1) + delta)
}

function pickTimeSlot(slot: string) {
  customTimeOpen.value = false
  preferredTime.value = preferredTime.value === slot ? '' : slot
}

function pickRegion(label: string, region: string) {
  fieldValues.value[label] = region
  recentRegions.value = rememberRegion('user', region)
}

async function load() {
  boot?.abort(); quoteJob?.abort()
  error.value = ''; quoteError.value = ''; submitFeedback.value = ''
  if (!session.tokens.user || !cart.scope) return
  const currentItems = items.value
  if (!currentItems.length) {
    batchQuote.value = undefined
    return
  }
  const job = boot = new AbortController(), signal = job.signal
  pending.value = true
  try {
    const policy = await getPurchasePolicy(signal)
    if (signal.aborted) return
    config.value = policy
    if (!allowed.value) return
    const uniqueProductIds = [...new Set(currentItems.map(r => r.product))]
    const products = await Promise.all(uniqueProductIds.map(pid => getCheckoutProduct(pid, signal).then(p => [pid, p] as const)))
    if (signal.aborted) return
    const meta: Record<string, { categoryId?: string; noticeRevision?: string; noticeHtml?: string; name?: string }> = Object.create(null)
    const catIds = new Set<string>()
    for (const [pid, prod] of products) {
      const n = purchaseNotice(prod)
      const catId = prod.categoryId ? String(prod.categoryId) : undefined
      if (catId) catIds.add(catId)
      meta[pid] = { categoryId: catId, noticeRevision: n?.revision, noticeHtml: n?.html, name: prod.name }
    }
    productMeta.value = meta
    const formEntries = await Promise.all([...catIds].map(cid => getFormFields(cid, signal).then(list => [cid, list] as const)))
    if (signal.aborted) return
    const cf: Record<string, FormField[]> = Object.create(null)
    for (const [cid, list] of formEntries) cf[cid] = list
    categoryFields.value = cf
    await refreshQuote()
  } catch (err) {
    if (!signal.aborted) error.value = err instanceof Error ? err.message : '合并结算资料加载失败'
  } finally {
    if (!signal.aborted) pending.value = false
  }
}

async function refreshQuote() {
  quoteJob?.abort()
  const token = session.tokens.user
  const currentItems = items.value
  const sig = quoteSignature.value
  quoteError.value = ''
  if (!token || !allowed.value || !currentItems.length) {
    batchQuote.value = undefined
    quotedSignature.value = ''
    quoting.value = false
    return
  }
  const signal = (quoteJob = new AbortController()).signal
  quoting.value = true
  try {
    const payload = currentItems.map(row => ({
      productId: row.product,
      skuId: row.sku || undefined,
      quantity: row.qty ?? 1,
      addonIds: row.addons?.length ? row.addons : undefined,
      designatedPlayerId: row.player || undefined,
    }))
    const result = await getBatchQuote(token, payload, signal)
    if (signal.aborted || sig !== quoteSignature.value) return
    batchQuote.value = result
    quotedSignature.value = sig
  } catch (err) {
    if (!signal.aborted) {
      batchQuote.value = undefined
      quotedSignature.value = ''
      quoteError.value = err instanceof Error ? err.message : '合并报价失败，请核对商品状态'
    }
  } finally {
    if (!signal.aborted) quoting.value = false
  }
}

async function submit() {
  const token = session.tokens.user
  const currentItems = items.value
  const quoted = batchQuote.value
  if (!token || !allowed.value || !quoted || !quoteFresh.value || quoting.value || submitting.value || uncertain.value) return
  if (notices.value.length && !noticeAccepted.value) {
    submitFeedback.value = '请先勾选确认商品下单提示'
    return
  }
  for (const field of uniqueFields.value) {
    const val = (fieldValues.value[field.fieldLabel] ?? '').trim()
    if (field.required && !val) {
      submitFeedback.value = `请填写「${field.fieldLabel}」`
      return
    }
    if (val && isRegionFieldLabel(field.fieldLabel)) {
      recentRegions.value = rememberRegion('user', val)
    }
  }
  submitting.value = true; submitFeedback.value = ''
  let sent = false
  try {
    const lineInputs = currentItems.map((row, idx) => {
      const q = quoted.items[idx]
      const catId = productMeta.value[row.product]?.categoryId
      const fieldsForCat = catId ? (categoryFields.value[catId] ?? []) : []
      const extraFields: Record<string, string> = {}
      for (const f of fieldsForCat) {
        const v = (fieldValues.value[f.fieldLabel] ?? '').trim()
        if (v) extraFields[f.fieldLabel] = v
      }
      return {
        productId: row.product,
        skuId: row.sku || undefined,
        quantity: row.qty ?? 1,
        addonIds: row.addons?.length ? row.addons : undefined,
        designatedPlayerId: row.player || undefined,
        specInfo: !row.sku && row.spec ? row.spec : undefined,
        noticeRevision: productMeta.value[row.product]?.noticeRevision || undefined,
        expectedAmount: money(q.amount),
        extraFields: Object.keys(extraFields).length ? extraFields : undefined,
      }
    })
    const keysToRemove = currentItems.map(cartKey)
    sent = true
    const created = await createOrderBatch(token, {
      items: lineInputs,
      expectedTotalAmount: money(quoted.totalAmount),
      preferredTime: preferredTime.value.trim() || undefined,
      remark: remark.value.trim() || undefined,
    })
    cart.removeMany(keysToRemove)
    await router.replace({ name: 'order-batch-payment', params: { batchNo: created.batchNo } })
  } catch (err) {
    const priceRejected = err instanceof ApiError && /金额|价格|库存|附加服务/.test(err.message)
    uncertain.value = sent && !priceRejected && (!(err instanceof ApiError) || err.code === 0 || err.code >= 500)
    submitFeedback.value = uncertain.value
      ? '未能确认合并下单结果，请先到我的订单核对，不要重复提交。'
      : err instanceof Error ? err.message : '合并下单失败'
    if (sent && !uncertain.value) void refreshQuote()
  } finally {
    submitting.value = false
  }
}

watch([() => session.tokens.user, () => cart.scope], () => { void load() }, { immediate: true })
watch(quoteSignature, () => { if (!pending.value && allowed.value) void refreshQuote() }, { flush: 'post' })
onScopeDispose(() => { boot?.abort(); quoteJob?.abort() })
</script>

<template>
  <RouterLink v-if="!session.tokens.user" class="button primary" :to="{ name: 'login', query: { redirect: route.fullPath } }">
    登录后合并结算
  </RouterLink>
  <LoadFeedback v-else :pending="owner.pending.value || pending" :error="error" @retry="load" />
  <template v-if="session.tokens.user && !owner.pending.value && !pending && !error">
    <section v-if="config && !allowed" class="card stack">
      <h2>购买已暂停</h2>
      <RouterLink class="button" to="/catalog">返回分类</RouterLink>
    </section>
    <section v-else-if="!items.length" class="card stack">
      <h2>购物车暂无待结算商品</h2>
      <p class="muted">先将想要的服务加入购物车，再勾选多项合并结算。</p>
      <RouterLink class="button primary" to="/catalog">去选购服务</RouterLink>
    </section>
    <form v-else class="stack checkout-form" @submit.prevent="submit">
      <section class="card stack batch-list-card" aria-label="合并结算商品清单">
        <header class="batch-head">
          <h2>已选服务（{{ items.length }} 项）</h2>
          <span v-if="quoting" class="quote-breathe-dot" aria-hidden="true"></span>
          <span v-if="quoting" class="sr-only">核价中</span>
        </header>
        <p v-if="quoteError" role="alert">{{ quoteError }}</p>
        <article v-for="(row, idx) in items" :key="cartKey(row)" class="batch-item">
          <div class="batch-thumb" aria-hidden="true">
            <MediaImage v-if="row.cover" :src="row.cover" alt="" />
          </div>
          <div class="batch-item-body">
            <div class="batch-item-top">
              <strong>{{ row.title }}</strong>
              <span v-if="batchQuote?.items[idx]" class="batch-item-price">
                <AnimatedPrice :value="money(batchQuote.items[idx].amount)" />
              </span>
            </div>
            <div class="batch-tags">
              <span v-if="row.spec" class="batch-tag">{{ row.spec }}</span>
              <span v-if="row.player" class="batch-tag">指定打手</span>
              <span v-for="name in row.addonNames ?? []" :key="name" class="batch-tag is-addon">+ {{ name }}</span>
            </div>
            <div class="batch-qty-row">
              <div class="batch-qty" role="group" aria-label="调整数量">
                <button type="button" aria-label="减少数量" :disabled="(row.qty ?? 1) <= 1 || submitting" @click="stepQty(row, -1)">−</button>
                <span>{{ row.qty ?? 1 }}</span>
                <button type="button" aria-label="增加数量" :disabled="(row.qty ?? 1) >= 99 || submitting" @click="stepQty(row, 1)">+</button>
              </div>
              <button type="button" class="batch-remove" :disabled="submitting" @click="cart.remove(cartKey(row))">移除</button>
            </div>
          </div>
        </article>
      </section>

      <fieldset class="card stack checkout-card" :disabled="submitting || uncertain">
        <legend>期望开黑时间（选填）</legend>
        <div class="quick-chips" role="group" aria-label="快捷预约时段">
          <button
            v-for="slot in QUICK_TIME_SLOTS"
            :key="slot"
            type="button"
            class="quick-chip"
            :class="{ active: preferredTime === slot && !customTimeOpen }"
            :aria-pressed="preferredTime === slot && !customTimeOpen"
            @click="pickTimeSlot(slot)"
          >{{ slot }}</button>
          <button
            type="button"
            class="quick-chip"
            :class="{ active: customTimeOpen }"
            :aria-pressed="customTimeOpen"
            @click="customTimeOpen = !customTimeOpen"
          >自定义时间</button>
        </div>
        <label v-if="customTimeOpen || (preferredTime && !QUICK_TIME_SLOTS.includes(preferredTime as any))" class="control">
          预约时段说明
          <input v-model.trim="preferredTime" maxlength="120" placeholder="例如：今晚 21:30 后有空">
        </label>
      </fieldset>

      <fieldset v-if="uniqueFields.length" class="card stack checkout-card" :disabled="submitting || uncertain">
        <legend>下单信息（同步至本批所有订单）</legend>
        <div v-for="field in uniqueFields" :key="field.fieldLabel" class="field-group">
          <label class="control">
            {{ field.fieldLabel }}{{ field.required ? '（必填）' : '' }}
            <select v-if="field.fieldType === 'SELECT'" v-choice v-model="fieldValues[field.fieldLabel]" :required="!!field.required">
              <option value="">请选择</option>
              <option v-for="opt in fieldOptions(field)" :key="opt" :value="opt">{{ opt }}</option>
            </select>
            <textarea v-else-if="field.fieldType === 'TEXTAREA'" v-model="fieldValues[field.fieldLabel]" :required="!!field.required" :placeholder="field.placeholder" maxlength="500" rows="3"></textarea>
            <input v-else v-model="fieldValues[field.fieldLabel]" :required="!!field.required" :placeholder="field.placeholder" maxlength="500">
          </label>
          <div v-if="field.fieldType !== 'SELECT' && isRegionFieldLabel(field.fieldLabel)" class="quick-chips">
            <button
              v-for="region in regionSuggestions"
              :key="region"
              type="button"
              class="quick-chip"
              :class="{ active: fieldValues[field.fieldLabel] === region }"
              @click="pickRegion(field.fieldLabel, region)"
            >{{ region }}</button>
          </div>
        </div>
      </fieldset>

      <fieldset class="card stack checkout-card" :disabled="submitting || uncertain">
        <legend>订单备注（选填）</legend>
        <label class="control">
          给接单员留言
          <input v-model.trim="remark" maxlength="200" placeholder="例如：希望一起安排、优先语音沟通">
        </label>
      </fieldset>

      <section v-if="notices.length" class="card stack checkout-card" aria-label="合并下单提示确认">
        <label class="check">
          <input v-model="noticeAccepted" type="checkbox">
          我已阅读并同意本次所选 {{ notices.length }} 项服务的下单须知
        </label>
      </section>

      <p v-if="submitFeedback" role="alert">{{ submitFeedback }}</p>
      <RouterLink v-if="uncertain" class="button" :to="{ name: 'orders' }">前往我的订单核对</RouterLink>
      <footer v-else class="card ord-actions checkout-submit">
        <span v-if="batchQuote" class="submit-total">
          <small>合计 {{ batchQuote.totalQuantity }} 件</small>
          <strong class="price"><AnimatedPrice :value="totalAmountText" /></strong>
        </span>
        <button type="submit" class="button primary" :disabled="!quoteFresh || quoting || submitting" :aria-busy="submitting || undefined">
          提交合并订单
        </button>
      </footer>
    </form>
  </template>
</template>

<style scoped>
.checkout-form { gap: 12px; }
.sr-only {
  position: absolute; width: 1px; height: 1px; padding: 0; margin: -1px;
  overflow: hidden; clip: rect(0, 0, 0, 0); white-space: nowrap; border: 0;
}
fieldset { min-inline-size: 0; margin: 0; border: 1px solid color-mix(in srgb, var(--line) 70%, transparent); }
fieldset legend { font-size: .8125rem; font-weight: 650; letter-spacing: .01em; color: var(--muted); padding: 0; margin-block-end: 6px; }
.checkout-card, .batch-list-card {
  border-radius: 18px;
  background: var(--surface);
  border: 1px solid color-mix(in srgb, var(--line) 70%, transparent);
  box-shadow: 0 1px 2px rgb(15 23 42 / .04), 0 8px 24px rgb(15 23 42 / .06);
}
.checkout-form :deep(.control input),
.checkout-form :deep(.control textarea),
.checkout-form :deep(.control select) {
  background: var(--surface);
  border: 1px solid color-mix(in srgb, var(--line) 82%, transparent);
  border-radius: 12px;
  min-height: 44px;
  padding: 10px 13px;
  color: var(--text);
  transition: border-color 180ms ease, box-shadow 180ms ease;
}
.checkout-form :deep(.control input::placeholder),
.checkout-form :deep(.control textarea::placeholder) { color: var(--muted); }
.checkout-form :deep(.control input:focus),
.checkout-form :deep(.control textarea:focus),
.checkout-form :deep(.control select:focus) {
  outline: none;
  border-color: var(--accent);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--accent) 16%, transparent);
}
.batch-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.batch-head h2 { margin: 0; font-size: .98rem; font-weight: 750; }
.quote-breathe-dot { width: 6px; height: 6px; border-radius: 50%; background: var(--accent); animation: quote-breathe 1.2s ease-in-out infinite; }
@keyframes quote-breathe { 0%, 100% { opacity: .35; } 50% { opacity: 1; } }
.batch-item {
  display: grid; grid-template-columns: 58px minmax(0, 1fr); gap: 12px;
  padding-block: 10px; border-top: 1px solid color-mix(in srgb, var(--line) 68%, transparent);
}
.batch-thumb { width: 58px; height: 58px; border-radius: 12px; overflow: hidden; background: var(--ui-subtle); }
.batch-thumb :deep(img) { width: 100%; height: 100%; object-fit: cover; display: block; }
.batch-item-body { display: grid; gap: 6px; min-width: 0; }
.batch-item-top { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; }
.batch-item-top strong { font-size: .92rem; font-weight: 650; overflow-wrap: anywhere; }
.batch-item-price { font-size: 1rem; font-weight: 800; color: var(--text); font-feature-settings: 'tnum'; }
.batch-tags { display: flex; flex-wrap: wrap; gap: 4px; }
.batch-tag { padding: 2px 8px; border-radius: 999px; font-size: .72rem; background: var(--ui-subtle); color: var(--muted); }
.batch-tag.is-addon { background: color-mix(in srgb, var(--accent) 10%, transparent); color: var(--accent); }
.batch-qty-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.batch-qty { display: inline-flex; align-items: center; gap: 2px; padding: 2px; border-radius: 999px; background: var(--ui-subtle); }
.batch-qty button { width: 28px; height: 28px; border: 0; border-radius: 50%; background: var(--surface); color: var(--text); font-weight: 700; cursor: pointer; transition: transform 120ms ease; }
.batch-qty button:active:not(:disabled) { transform: scale(.92); }
.batch-qty button:disabled { opacity: .4; cursor: default; }
.batch-qty span { min-width: 24px; text-align: center; font-size: .82rem; font-weight: 650; font-variant-numeric: tabular-nums; font-feature-settings: 'tnum'; }
.batch-remove { border: 0; background: none; color: var(--muted); font-size: .8rem; cursor: pointer; }
.quick-chips { display: flex; flex-wrap: wrap; gap: 7px; }
.quick-chip {
  min-height: 34px; padding: 5px 12px; border-radius: var(--ui-radius-pill);
  border: 1px solid color-mix(in srgb, var(--line) 80%, transparent); background: var(--surface);
  color: var(--text); font-size: .8rem; font-weight: 550; cursor: pointer;
  transition: transform 120ms ease, border-color 180ms ease, background-color 180ms ease, color 180ms ease;
}
.quick-chip:active { transform: scale(.97); }
.quick-chip.active { border-color: var(--accent); background: color-mix(in srgb, var(--accent) 8%, var(--surface)); color: var(--accent); font-weight: 650; }
.field-group { display: grid; gap: 8px; }
.checkout-submit {
  position: sticky; bottom: 0; z-index: 2; margin-inline: calc(-1 * var(--ui-gutter));
  padding: 12px var(--ui-gutter) calc(12px + env(safe-area-inset-bottom)); border-radius: 0;
  border-top: 1px solid color-mix(in srgb, var(--line) 70%, transparent);
  background: color-mix(in srgb, var(--surface) 92%, transparent);
  backdrop-filter: blur(16px);
  -webkit-backdrop-filter: blur(16px);
}
.submit-total { display: flex; flex-direction: column; gap: 1px; }
.submit-total small { font-size: .72rem; color: var(--muted); }
.checkout-submit > .button { flex: 1 1 7.5rem; min-height: 46px; border-radius: var(--ui-radius-pill); font-weight: 700; transition: transform 120ms ease, opacity 160ms ease; }
.checkout-submit > .button:active:not(:disabled) { transform: scale(.98); }
.checkout-submit > .button:disabled { opacity: .5; }
.checkout-submit .price { font-size: 1.28rem; font-weight: 800; color: var(--text); font-feature-settings: 'tnum'; }
@media (prefers-reduced-motion: reduce) {
  .quote-breathe-dot { animation: none; opacity: 1; }
  .batch-qty button, .quick-chip, .checkout-submit > .button { transition: none; }
  .batch-qty button:active, .quick-chip:active, .checkout-submit > .button:active { transform: none; }
}
</style>
<style src="./order-layout.css"></style>
