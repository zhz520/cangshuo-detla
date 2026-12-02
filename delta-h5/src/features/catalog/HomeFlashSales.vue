<script setup lang="ts">
import { computed } from 'vue'
import MediaImage from '../../shared/MediaImage.vue'
import { countdown, flashPrice, stockPercent, type FlashRow } from './flashPresentation'

const props = defineProps<{items: readonly FlashRow[]; now: number}>()
const rows = computed(() => props.items.map(sale => ({
  sale, money:flashPrice(sale.price,sale.originalPrice), percent:stockPercent(sale.soldCount,sale.totalStock),
  action:sale.state === 'UPCOMING' ? '未开抢' : sale.state === 'SOLD_OUT' ? '已售罄' : !sale.published ? '上架中' : '去抢购',
})))
</script>

<template>
  <section v-if="rows.length" class="section home-flash-sales" aria-labelledby="flash-heading">
    <header class="heading">
      <h2 id="flash-heading">限时秒杀</h2><span>抢购优惠，数量有限</span>
    </header>
    <ul>
      <li v-for="{sale,money,percent,action} in rows" :key="sale.id" class="card flash-card" :data-state="sale.state">
        <MediaImage class="flash-cover" :src="sale.productImage ?? undefined" :alt="sale.productImage ? '' : '暂无封面'"/>
        <div class="flash-info">
          <h3>{{ sale.productName }}</h3>
          <div class="flash-time">
            {{ sale.state === 'UPCOMING' ? '距开始' : '距结束' }}
            <span>{{ countdown(sale.state === 'UPCOMING' ? sale.startsAtMs : sale.endsAtMs, now) }}</span>
          </div>
          <div class="flash-stock">
            <span class="stock-track" aria-hidden="true" v-if="percent !== undefined"><i :style="{width:percent+'%'}"/></span>
            <span v-if="Number.isSafeInteger(sale.soldCount)">已抢 {{ sale.soldCount }} 件</span>
            <span class="visually-hidden">剩余 {{ sale.remainingStock }} 件，共 {{ sale.totalStock }} 件</span>
          </div>
        </div>
        <div class="flash-offer" :class="{wide:money.current.length>7}">
          <div class="flash-prices">
            <strong class="price" aria-label="秒杀价"><small>¥</small>{{ money.current }}</strong>
            <del v-if="money.original" aria-label="商品原价">¥{{ money.original }}</del>
            <span v-if="money.discount" class="discount">{{ money.discount }}</span>
          </div>
          <RouterLink v-if="action==='去抢购'" class="button primary flash-action"
            :to="{name:'product',params:{id:sale.productId},query:{flash:String(sale.id)}}" :aria-label="'去抢购：'+sale.productName">去抢购</RouterLink>
          <button v-else class="button flash-action" type="button" disabled>{{ action }}</button>
        </div>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.home-flash-sales .heading span,.flash-time,.flash-stock,.flash-prices del,.discount { font-size:var(--ui-font-caption); }
.home-flash-sales .heading span,.flash-time,.flash-stock,.flash-prices del { color:var(--muted); }
.home-flash-sales ul { display:grid; gap:var(--ui-space-2); margin:0; padding:0; list-style:none; }
.flash-card { display:grid; grid-template-columns:clamp(64px,21%,108px) minmax(0,1fr); align-items:start;
  column-gap:var(--ui-space-3); row-gap:var(--ui-space-1); padding:var(--ui-space-3); }
.flash-cover { grid-column:1; grid-row:1 / 3; aspect-ratio:1; }
.flash-info,.flash-prices { min-width:0; }
.flash-info { display:grid; gap:var(--ui-space-1); }
h3 { font-size:var(--ui-font-body); font-weight:700; overflow:hidden; overflow-wrap:anywhere;
  display:-webkit-box; -webkit-line-clamp:2; -webkit-box-orient:vertical; }
.flash-time,.flash-stock,.flash-offer { font-variant-numeric:tabular-nums; }
.flash-time span { color:var(--text); white-space:nowrap; }
.flash-stock { display:flex; gap:var(--ui-space-2); align-items:center; white-space:nowrap; }
.stock-track { background:var(--ui-subtle); flex:1; height:6px; border-radius:var(--ui-radius-pill); overflow:hidden; }
.stock-track i { display:block; background:var(--accent); height:100%; border-radius:inherit; }
.flash-offer { grid-column:2; display:flex; gap:var(--ui-space-2); align-items:center; justify-content:space-between; min-width:0; }
.flash-prices { display:flex; align-items:baseline; flex-wrap:wrap; gap:0 var(--ui-space-1); line-height:1.35; }
.flash-prices > *, .flash-action { white-space:nowrap; }
.price { font-size:var(--ui-font-page); letter-spacing:-.035em; }
.price small { font-size:var(--ui-font-caption); margin-right:1px; }
.discount { border-radius:var(--ui-radius-pill); padding:0 var(--ui-space-1); background:var(--ui-subtle); color:var(--text); }
.flash-action { flex:none; border-radius:var(--ui-radius-pill); padding-inline:var(--ui-space-3); font-size:var(--ui-font-caption); }
.flash-action:disabled { opacity:1; color:var(--muted); }
.flash-action:focus-visible { outline:2px solid var(--focus); }
@media (max-width:359px) {
  .flash-card { column-gap:var(--ui-space-2); }
  .flash-cover { grid-row:1; }
  .flash-offer { grid-column:1 / -1; }
}
@media (min-width:360px) and (max-width:440px) {
  .flash-cover:has(~ .wide) { grid-row:1; }
  .flash-offer.wide { grid-column:1 / -1; }
}
</style>
