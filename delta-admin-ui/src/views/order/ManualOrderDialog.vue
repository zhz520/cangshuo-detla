<template>
  <el-dialog v-model="visible" title="新增待支付订单" width="min(480px, calc(100vw - 24px))"
    :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <el-form label-position="top" :disabled="saving" @submit.prevent="save">
      <el-form-item label="客户 ID" required><el-input v-model.trim="form.userId" inputmode="numeric" maxlength="19" /></el-form-item>
      <el-form-item label="商品" required>
        <el-select v-model="form.productId" filterable remote :remote-method="search" :loading="searching"
          placeholder="搜索上架商品" @visible-change="open => open && search('')" @change="loadSkus">
          <el-option v-for="p in products" :key="p.id" :value="p.id" :label="p.name" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="catalog?.required" label="规格" required>
        <el-select v-model="form.skuId" placeholder="请选择规格">
          <el-option v-for="s in catalog.items" :key="s.id" :value="s.id" :disabled="s.stock < 1"
            :label="s.name + ' · ¥' + s.price + (s.stock < 1 ? '（售罄）' : '')" />
        </el-select>
      </el-form-item>
      <el-form-item label="游戏账号"><el-input v-model="form.gameAccount" maxlength="128" /></el-form-item>
      <el-form-item label="联系方式"><el-input v-model="form.contact" maxlength="64" /></el-form-item>
      <el-form-item label="备注"><el-input v-model="form.remark" type="textarea" maxlength="500" show-word-limit /></el-form-item>
      <p v-if="error" role="alert">{{ error }}</p>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible=false">返回</el-button>
      <el-button type="primary" :loading="saving" :disabled="!valid" @click="save">创建待支付订单</el-button>
    </template>
  </el-dialog>
</template>
<script setup>
import { computed, ref, watch } from 'vue'
import { getProductList } from '@/api/product'
import { adminOrderCreateManual, orderProductOptions } from '@/api/orders'
import { ElMessage } from '@/utils/confirmation-service'

const visible = defineModel({ type: Boolean })
const emit = defineEmits(['saved'])
const empty = () => ({ userId:'', productId:null, skuId:null, gameAccount:'', contact:'', remark:'' })
const form=ref(empty()), products=ref([]), catalog=ref(null), error=ref(''), saving=ref(false), searching=ref(false)
let productRequest=0, skuRequest=0
const valid=computed(()=>/^[1-9]\d{0,18}$/.test(form.value.userId) && form.value.productId && catalog.value &&
  (!catalog.value.required || form.value.skuId))
watch(visible, open=>{
  ++productRequest; ++skuRequest
  if (open) {form.value=empty(); catalog.value=null; error.value=''; products.value=[]}
})
async function search(keyword) {
  const job=++productRequest
  searching.value=true
  try {
    const res=await getProductList({keyword, status:1, pageSize:30, pageNum:1})
    if (job===productRequest) products.value=res.data?.records || []
  } catch(e) {if(job===productRequest) error.value=e.message || '读取商品失败'}
  finally {if(job===productRequest) searching.value=false}
}
async function loadSkus(id) {
  const job=++skuRequest
  error.value=''; catalog.value=null; form.value.skuId=null
  try {const res=await orderProductOptions(id); if(job===skuRequest) catalog.value=res.data}
  catch(e) {if(job===skuRequest) error.value=e.message || '读取商品规格失败，请重新选择商品'}
}
// 代客手工单只创建待支付订单；应付金额以服务端创建回执为准。
async function save() {
  if(saving.value || !valid.value) return
  saving.value=true; error.value=''
  try {
    const {data}=await adminOrderCreateManual({...form.value})
    ElMessage.success('已创建待支付订单 '+data.orderNo+'，应付 ¥'+data.amount)
    visible.value=false; emit('saved')
  } catch(e) {error.value=e.message || '创建失败'}
  finally {saving.value=false}
}
</script>
<style scoped>p[role=alert]{color:var(--el-color-danger)}</style>
