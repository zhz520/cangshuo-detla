<script setup lang="ts">
import UiIcon from '../../shared/UiIcon.vue'
import { displayPrice } from '../../shared/displayPrice'
import type { CatalogItem } from './api'
import { rememberSharedMedia } from '../../shared/sharedMedia'
import MediaImage from '../../shared/MediaImage.vue'
defineProps<{ items: CatalogItem[];player?:string;bookingPlayer?:string;layout?:'list' }>()
function amount(value?: number | string) {
  const display=displayPrice(value)
  return display?'¥'+display:'查看价格'
}
</script>
<template>
  <div :class="layout==='list'?'result-list':'cards'">
    <template v-for="item in items" :key="item.id">
      <RouterLink v-if="item.id" :to="bookingPlayer ? {name:'checkout',params:{id:item.id},query:{player:bookingPlayer}} : { name: 'product', params: { id: item.id },query:player?{player}:{} }" :class="layout==='list'?'result-row':'card'" data-product-presentation @click.capture="!bookingPlayer && rememberSharedMedia($event,item)">
        <MediaImage :src="item.coverImage" :data-shared-media="'product:'+item.id" data-shared-end="card" />
        <div class="product-copy">
          <p data-product-text="title" class="title card-title">{{ item.name }}</p>
          <p v-if="item.subtitle" data-product-text="subtitle" class="muted">{{ item.subtitle }}</p>
          <p class="price"><template v-if="bookingPlayer">确认页查看指定报价</template><template v-else>{{ item.skuRequired ? (item.skuStartingPrice == null ? '暂无可售规格' : amount(item.skuStartingPrice) + ' 起') : amount(item.minPrice ?? item.price) }}</template></p>
          <span class="card-arrow" aria-hidden="true"><UiIcon name="ui-arrow" :size="16"/></span>
        </div>
      </RouterLink>
    </template>
  </div>
</template>

<style scoped>
.cards, .result-list { display: grid; gap: var(--ui-space-2); min-width: 0; }
.cards .card { display: grid; grid-template-rows: auto 1fr; padding: 0; overflow: hidden; }
.cards .product-copy { display: flex; flex-direction: column; align-items: stretch; }
.cards .price { margin-block-start: auto; padding-block-start: var(--ui-space-2); }
.cards .media { aspect-ratio: 16 / 9; border-radius: 0; }
.cards .product-copy { padding: var(--ui-space-3); }
.product-copy { position: relative; min-width: 0; overflow-wrap: anywhere; }
.card-title { margin: 0; font-size: .9375rem; font-weight: 650; line-height: 1.4; }
.product-copy .muted { margin-block-start: var(--ui-space-1); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: .8125rem; line-height: 1.4; }
.price { margin-block-start: var(--ui-space-2); padding-inline-end: var(--ui-space-6); line-height: 1.4; font-size: .9375rem; }
.card-arrow { position: absolute; inset: auto var(--ui-space-3) var(--ui-space-3) auto; display: grid; place-items: center; width: 22px; height: 22px; color: var(--text); }


.result-row {
  display: grid; grid-template-columns: clamp(64px,21vw,100px) minmax(0,1fr); gap: var(--ui-space-3);
  align-items: center; padding: var(--ui-space-2); border-radius: var(--ui-radius-md);
  background: var(--surface); box-shadow: var(--theme-elevation,var(--ui-shadow));
}
.result-row .product-copy { min-height: 100%; display: flex; flex-direction: column; justify-content: center; }
.result-row .price { margin-block-start: auto; padding-block-start: var(--ui-space-1); }
.result-list .media { aspect-ratio: 1; border-radius: var(--ui-radius-sm); }
.result-list .card-arrow { inset: auto 0 0 auto; }
@media (prefers-reduced-motion: no-preference) {
  a:active .card-arrow { transform: translateX(2px); }
  .card-arrow { transition: transform var(--ui-motion-fast) ease; }
}
</style>
