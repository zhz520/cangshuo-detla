<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useSession } from '../../integrations/session'
import { useScopedResource } from '../../shared/useScopedResource'
import { getProfile } from '../account/api'
import MediaImage from '../../shared/MediaImage.vue'
import UiIcon from '../../shared/UiIcon.vue'
import { cartKey, useCart, type CartLine } from './cart'

const props = defineProps<{ line?: CartLine; addable?: boolean; checkoutEnabled: boolean; headerAction?: boolean }>()
const session = useSession(), cart = useCart(), dialog = ref<HTMLDialogElement>(), opened = ref(false), hint = ref('')

// A private cart is read only after the server has identified the signed-in user.
const owner = useScopedResource(() => (opened.value ? session.tokens.user : ''), s => getProfile(session.tokens.user, s))
watch([() => session.tokens.user, () => owner.data.value?.id], ([token, id]) => {
  cart.activate(token ? (id && /^[1-9]\d{0,18}$/.test(String(id)) ? String(id) : '') : 'guest')
  hint.value = ''
}, { immediate: true, flush: 'sync' })

const exists = computed(() => !!props.line && cart.rows.some(x => cartKey(x) === cartKey(props.line!)))
const ready = computed(() => !owner.pending.value && (!session.tokens.user || !!cart.scope))
const canAdd = computed(() => !!props.line && ready.value && !!props.addable && !exists.value && cart.rows.length < 50)
const showBatchSelection = computed(() => !!session.tokens.user && cart.rows.length > 1)
const canBatchCheckout = computed(() => showBatchSelection.value && props.checkoutEnabled && cart.selectedRows.length >= 2)

function open(event: MouseEvent) {
  const el = dialog.value
  if (!el || el.open) return
  opened.value = true; hint.value = ''
  if (event.currentTarget instanceof HTMLElement) event.currentTarget.focus({ preventScroll: true })
  el.showModal()
}
function add() {
  if (dialog.value?.open && props.line && canAdd.value && cart.add(props.line)) hint.value = '已加入购物车'
}
function step(row: CartLine, delta: number) {
  cart.setQty(cartKey(row), (row.qty ?? 1) + delta)
}
function checkoutTo(row: CartLine) {
  const qty = row.qty ?? 1
  return {
    name: 'checkout',
    params: { id: row.product },
    query: {
      ...(row.sku ? { sku: row.sku } : {}),
      ...(row.player ? { player: row.player } : {}),
      ...(qty > 1 ? { qty: String(qty) } : {}),
      ...(row.addons?.length ? { addons: row.addons.join(',') } : {}),
      cart: '1',
    },
  }
}
</script>
<template>
  <button :class="headerAction ? 'header-action cart-header-btn' : 'cart-button'" type="button" aria-label="购物车" aria-haspopup="dialog" @click="open">
    <UiIcon name="cart" />
    <span v-if="!headerAction">购物车</span>
    <b v-if="cart.rows.length">{{ cart.totalCount }}</b>
  </button>
  <dialog ref="dialog" aria-labelledby="cart-title" class="cart-sheet ui-overlay-frame" data-presentation="sheet">
    <header class="heading ui-overlay-head">
      <div class="cart-head-copy">
        <h2 id="cart-title" class="ui-overlay-title">购物车</h2>
        <span v-if="ready && cart.rows.length" class="cart-count">{{ cart.rows.length }} 项 · 共 {{ cart.totalCount }} 件</span>
      </div>
      <div class="cart-head-actions">
        <button v-if="ready && showBatchSelection" type="button" class="cart-clear-btn" @click="cart.toggleSelectAll()">
          {{ cart.allSelected ? '取消全选' : '全选' }}
        </button>
        <button v-if="ready && cart.rows.length" type="button" class="cart-clear-btn" @click="cart.clear()">清空</button>
        <button type="button" class="button ui-overlay-close" aria-label="关闭" autofocus @click="dialog?.close()"><UiIcon name="ui-close" /></button>
      </div>
    </header>
    <div class="ui-overlay-body">
      <p v-if="owner.pending.value" role="status">正在读取购物车…</p>
      <button v-else-if="!ready" type="button" class="button" @click="owner.reload">重试读取购物车</button>
      <template v-else>
        <div v-if="!cart.rows.length" class="cart-empty">
          <p class="empty">购物车还是空的</p>
          <RouterLink v-if="!line" class="button" to="/catalog" @click="dialog?.close()">去逛逛服务</RouterLink>
        </div>
        <div v-for="row in cart.rows" :key="cartKey(row)" class="cart-line" :class="{ 'has-check': showBatchSelection }">
          <label v-if="showBatchSelection" class="cart-check">
            <input
              type="checkbox"
              :checked="cart.selectedKeys.includes(cartKey(row))"
              :aria-label="'选择 ' + row.title"
              @change="cart.toggleSelect(cartKey(row))"
            >
          </label>
          <div class="cart-thumb" aria-hidden="true">
            <MediaImage v-if="row.cover" :src="row.cover" alt="" />
            <UiIcon v-else name="cart" :size="18" />
          </div>
          <div class="cart-info">
            <RouterLink class="cart-title-link" :to="{ name: 'product', params: { id: row.product } }" @click="dialog?.close()"><strong>{{ row.title }}</strong></RouterLink>
            <div class="cart-meta">
              <span v-if="row.spec" class="cart-tag">{{ row.spec }}</span>
              <span v-if="row.player" class="cart-tag">指定打手</span>
              <span v-for="name in row.addonNames ?? []" :key="name" class="cart-tag is-addon">+ {{ name }}</span>
            </div>
            <div class="cart-row-tools">
              <div class="cart-qty" role="group" aria-label="购买数量">
                <button type="button" aria-label="减少数量" :disabled="(row.qty ?? 1) <= 1" @click="step(row, -1)">−</button>
                <span>{{ row.qty ?? 1 }}</span>
                <button type="button" aria-label="增加数量" :disabled="(row.qty ?? 1) >= 99" @click="step(row, 1)">+</button>
              </div>
              <button type="button" class="button cart-remove" @click="cart.remove(cartKey(row))">移除</button>
              <RouterLink v-if="checkoutEnabled" class="button primary cart-go" :to="checkoutTo(row)" @click="dialog?.close()">去结算</RouterLink>
              <button v-else type="button" class="button cart-go" disabled>购买已暂停</button>
            </div>
          </div>
        </div>
        <small v-if="cart.rows.length >= 50">购物车最多保存 50 项</small>
        <p v-if="hint" role="status" class="cart-hint">{{ hint }}</p>
      </template>
    </div>
    <footer v-if="ready && (line || canBatchCheckout)" class="ui-overlay-foot" :class="{ 'cart-foot-multi': line && canBatchCheckout }">
      <button v-if="line" type="button" class="button add" :class="{ primary: !canBatchCheckout }" :disabled="!canAdd" @click="add">{{ exists ? '已加入购物车' : !addable ? '当前不可加入' : '加入当前商品' }}</button>
      <RouterLink v-if="canBatchCheckout" class="button primary batch-go" :to="{ name: 'checkout-cart' }" @click="dialog?.close()">合并结算（{{ cart.selectedRows.length }} 项 · {{ cart.selectedCount }} 件）</RouterLink>
    </footer>
  </dialog>
</template>

<style scoped>
.cart-button { display: grid; place-items: center; position: relative; background: none; border: 0; color: var(--text); font-size: .75rem; min-width: 48px; min-height: 44px; cursor: pointer; }
.cart-header-btn { position: relative; }
.cart-button b, .cart-header-btn b {
  position: absolute; inset: 2px 2px auto auto; min-width: 17px; height: 17px;
  display: grid; place-items: center; padding-inline: 4px;
  color: var(--on-accent); background: var(--accent); border-radius: var(--ui-radius-pill);
  font-size: .68rem; font-weight: 700; font-variant-numeric: tabular-nums;
}
.cart-head-copy { display: flex; align-items: baseline; gap: 8px; min-width: 0; }
.cart-count { font-size: .75rem; color: var(--muted); font-variant-numeric: tabular-nums; }
.cart-head-actions { display: flex; align-items: center; gap: 6px; }
.cart-clear-btn {
  min-height: 32px; padding: 0 10px; border: 0; border-radius: var(--ui-radius-pill);
  background: var(--ui-subtle); color: var(--muted); font-size: .78rem; font-weight: 550; cursor: pointer;
}
.cart-empty { display: grid; justify-items: center; gap: 10px; padding-block: var(--ui-space-5); }
.cart-sheet .empty, .cart-sheet [role=status] { padding-block: var(--ui-space-3); margin: 0; }
.cart-hint { text-align: center; font-size: .8125rem; color: var(--accent); font-weight: 600; }
.cart-line {
  display: grid; grid-template-columns: 52px minmax(0, 1fr); gap: 12px; align-items: start;
  padding-block: 12px; border-bottom: 1px solid color-mix(in srgb, var(--line) 75%, transparent);
}
.cart-line.has-check { grid-template-columns: 24px 52px minmax(0, 1fr); gap: 10px; }
.cart-check {
  display: grid; place-items: center; min-height: 52px; cursor: pointer;
}
.cart-check input { width: 18px; height: 18px; accent-color: var(--accent); cursor: pointer; }
.cart-thumb {
  width: 52px; height: 52px; border-radius: 12px; overflow: hidden;
  display: grid; place-items: center; background: var(--ui-subtle); color: var(--muted);
}
.cart-thumb :deep(img) { width: 100%; height: 100%; object-fit: cover; display: block; }
.cart-info { display: grid; gap: 6px; min-width: 0; }
.cart-title-link { color: var(--text); overflow-wrap: anywhere; }
.cart-title-link strong { font-size: .92rem; font-weight: 650; line-height: 1.3; }
.cart-meta { display: flex; flex-wrap: wrap; gap: 4px; }
.cart-tag {
  padding: 2px 8px; border-radius: var(--ui-radius-pill); font-size: .72rem;
  background: var(--ui-subtle); color: var(--muted);
}
.cart-tag.is-addon {
  background: color-mix(in srgb, var(--accent) 10%, transparent);
  color: var(--accent);
}
.cart-row-tools { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-top: 2px; }
.cart-qty {
  display: inline-flex; align-items: center; border-radius: var(--ui-radius-pill);
  background: var(--ui-subtle); padding: 2px; gap: 2px;
}
.cart-qty button {
  width: 28px; height: 28px; border: 0; border-radius: 50%; background: var(--surface);
  color: var(--text); font-weight: 700; display: grid; place-items: center; cursor: pointer;
  transition: transform 120ms ease, opacity 160ms ease;
}
.cart-qty button:active:not(:disabled) { transform: scale(.92); }
.cart-qty button:disabled { opacity: .4; cursor: default; }
.cart-qty span { min-width: 24px; text-align: center; font-size: .8125rem; font-weight: 650; font-variant-numeric: tabular-nums; font-feature-settings: 'tnum'; }
.cart-remove { min-height: 32px; padding-inline: 10px; font-size: .78rem; margin-inline-start: auto; }
.cart-go { min-height: 32px; padding-inline: 12px; font-size: .78rem; border-radius: var(--ui-radius-pill); transition: transform 120ms ease; }
.cart-go:active { transform: scale(.97); }
.cart-foot-multi { display: grid; gap: 8px; }
.add, .batch-go { inline-size: 100%; border-radius: var(--ui-radius-pill); transition: transform 120ms ease, opacity 160ms ease; }
.add:active:not(:disabled), .batch-go:active { transform: scale(.98); }
@media (prefers-reduced-motion: reduce) {
  .cart-qty button, .cart-go, .add, .batch-go { transition: none; }
  .cart-qty button:active, .cart-go:active, .add:active, .batch-go:active { transform: none; }
}
</style>
