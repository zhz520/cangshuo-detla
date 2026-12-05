<script setup>
import { vElasticCount } from '@/utils/elastic-count.js'
import { onBeforeUnmount, ref, watch } from 'vue'
import { getProductSkus, saveProductSku } from '@/api/product'

const props=defineProps({productId:{type:String,required:true}})
const rows=ref([]),editing=ref(null),pending=ref(false),busy=ref(false),feedback=ref(''),error=ref('')
let generation=0
const draft=()=>({id:undefined,revision:undefined,name:'',price:undefined,stock:0,enabled:false})
watch(()=>props.productId,()=>{editing.value=null;feedback.value='';busy.value=false;void load()},{immediate:true})
onBeforeUnmount(()=>generation++)
async function load(){
  const id=props.productId,job=++generation
  pending.value=true;error.value=''
  try {const reply=await getProductSkus(id);if(job===generation)rows.value=reply.data??[]}
  catch(e){if(job===generation){rows.value=[];error.value=e?.message||'规格读取失败，请重试'}}
  finally{if(job===generation)pending.value=false}
}
function edit(row){feedback.value='';error.value='';editing.value=row?{...row,price:Number(row.price)}:draft()}
async function save(){
  const data=editing.value,job=generation
  if(!data||busy.value)return
  const name=data.name.trim()
  if(!name||!Number.isFinite(data.price)||data.price<0.01||!Number.isSafeInteger(data.stock)||data.stock<0){
    error.value='请填写规格名称、正数价格与非负整数库存'
    return
  }
  busy.value=true;error.value='';feedback.value=''
  try{
    await saveProductSku(props.productId,{...data,name})
    if(job!==generation)return
    editing.value=null;feedback.value='规格已保存'
    await load()
  }catch(e){if(job===generation)error.value=e?.response?.data?.msg||e?.message||'规格保存失败，请刷新后重试'}
  finally{busy.value=false}
}
function reload(){editing.value=null;feedback.value='';void load()}
</script>

<template>
  <section class="sku-editor" aria-labelledby="sku-editor-title">
    <div class="sku-heading"><h2 id="sku-editor-title">商品规格</h2>
      <el-button :disabled="busy||pending" @click="reload">重新加载规格</el-button>
      <el-button type="primary" :disabled="busy||pending||rows.length>=50" @click="edit()">新增规格</el-button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="feedback" role="status">{{ feedback }}</p>
    <p v-if="!pending&&!rows.length&&!editing&&!error">暂无规格，商品按基础价格销售。</p>
    <p v-if="rows.length">库存显示当前可售数量。停用全部规格后，该商品不可下单。</p>
    <div v-loading="pending" class="sku-list">
      <article v-for="row in rows" :key="row.id" class="sku-row">
        <strong>{{ row.name }}</strong><span>¥{{ row.price }}</span><span>可售 {{ row.stock }}</span>
        <span>{{ row.enabled?'在售':'已停用' }}</span>
        <el-button :disabled="busy||pending" :aria-label="'编辑规格 '+row.name" @click="edit(row)">编辑</el-button>
      </article>
    </div>
    <p v-if="editing&&!rows.length">保存首个规格后，该商品只能按规格购买。</p>
    <el-form v-if="editing" label-position="top" class="sku-form" @submit.prevent="save">
      <el-form-item label="规格名称" required><el-input v-model="editing.name" :disabled="busy" maxlength="80" placeholder="例如：双人 / 60 分钟" aria-label="规格名称"/></el-form-item>
      <el-form-item label="规格价格（元）" required><el-input-number v-model="editing.price" :disabled="busy" :min="0.01" :max="1000000" :precision="2" aria-label="规格价格"/></el-form-item>
      <el-form-item label="可售库存" required><el-input-number v-elastic-count v-model="editing.stock" :disabled="busy" :min="0" :max="100000000" :precision="0" aria-label="可售库存"/></el-form-item>
      <el-form-item label="在售"><el-switch v-model="editing.enabled" :disabled="busy" aria-label="在售"/></el-form-item>
      <div class="sku-heading">
        <el-button type="primary" :loading="busy" native-type="submit" @click.prevent="save">保存规格</el-button>
        <el-button :disabled="busy" @click="editing=null;error=''">取消编辑规格</el-button>
      </div>
    </el-form>
  </section>
</template>

<style scoped>
.sku-editor{border-top:1px solid var(--el-border-color);margin-top:24px;padding-top:20px;display:grid;gap:12px}
.sku-heading,.sku-row{display:flex;align-items:center;flex-wrap:wrap;gap:12px}
.sku-heading h2{margin:0;margin-right:auto;font-size:18px}
.sku-row{padding:10px 0;border-bottom:1px solid var(--el-border-color-light)}
.sku-row strong{flex:1 1 12ch;overflow-wrap:anywhere}
.sku-form{max-width:520px;margin-top:10px}
</style>
