<script setup lang="ts">
import type { Quote } from './checkout'
import { displayPrice } from '../../shared/displayPrice'
defineProps<{price:Partial<Quote>}>()
</script>
<template>
  <div class="quote-lines">
    <p v-if="price.baseAmount != null && (Number(price.addonAmount)>0 || Number(price.priceIncreaseAmount)>0 || Number(price.memberDiscountAmount)>0 || Number(price.couponDiscountAmount)>0)"><span>商品小计</span> <b>¥{{ displayPrice(price.baseAmount) }}</b></p>
    <p v-if="Number(price.addonAmount)>0"><span>附加服务<template v-if="price.addons?.length">（{{ price.addons.map(a => a.name).join('、') }}）</template></span> <b>+¥{{ displayPrice(price.addonAmount) }}</b></p>
    <p v-if="price.playerLevelName"><span>打手等级：</span><b>{{ price.playerLevelName }}</b></p>
    <p v-if="Number(price.priceIncreaseAmount)>0"><span>打手加价 <template v-if="Number(price.priceIncreaseRate)>0">{{ price.priceIncreaseRate }}% · </template></span><b>¥{{ displayPrice(price.priceIncreaseAmount) }}</b></p>
    <p v-if="Number(price.memberDiscountAmount)>0"><span>会员优惠<template v-if="price.memberTier">（{{ price.memberTier }}）</template></span> <b>−¥{{ displayPrice(price.memberDiscountAmount) }}</b></p>
    <p v-if="Number(price.couponDiscountAmount)>0"><span>优惠券减免<template v-if="price.couponName">（{{ price.couponName }}）</template></span> <b>−¥{{ displayPrice(price.couponDiscountAmount) }}</b></p>
  </div>
</template>
<style scoped>
.quote-lines{display:grid;gap:var(--ui-space-1);min-width:0}
.quote-lines:empty{display:none}
.quote-lines p{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:var(--ui-space-2);align-items:baseline;color:var(--muted);font-size:.875rem}
.quote-lines b{font-weight:600;color:var(--text);font-variant-numeric:tabular-nums;text-align:end}
</style>
