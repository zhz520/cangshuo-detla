<script setup>
import { onBeforeUnmount, ref, watch } from 'vue'
import { deleteProductAddon, getProductAddons, saveProductAddon } from '@/api/product'

const props = defineProps({ productId: { type: String, required: true } })
const rows = ref([]), editing = ref(null), pending = ref(false), busy = ref(false), feedback = ref(''), error = ref('')
let generation = 0
const draft = () => ({ id: undefined, revision: undefined, name: '', price: 10, description: '', sortOrder: rows.value.length, enabled: true })

watch(() => props.productId, () => { editing.value = null; feedback.value = ''; busy.value = false; void load() }, { immediate: true })
onBeforeUnmount(() => generation++)

async function load() {
  const id = props.productId, job = ++generation
  pending.value = true; error.value = ''
  try {
    const reply = await getProductAddons(id)
    if (job === generation) rows.value = reply.data ?? []
  } catch (e) {
    if (job === generation) { rows.value = []; error.value = e?.message || '附加服务读取失败，请重试' }
  } finally {
    if (job === generation) pending.value = false
  }
}

function edit(row) {
  feedback.value = ''; error.value = ''
  editing.value = row
    ? { ...row, price: Number(row.price), sortOrder: Number(row.sortOrder ?? 0), description: row.description ?? '' }
    : draft()
}

async function save() {
  const data = editing.value, job = generation
  if (!data || busy.value) return
  const name = data.name.trim()
  if (!name || !Number.isFinite(data.price) || data.price < 0 || data.price > 100000) {
    error.value = '请填写附加服务名称和 0 ~ 100000 元的加价金额'
    return
  }
  busy.value = true; error.value = ''; feedback.value = ''
  try {
    await saveProductAddon(props.productId, {
      id: data.id,
      revision: data.revision,
      name,
      price: Number(data.price.toFixed(2)),
      description: (data.description ?? '').trim(),
      sortOrder: Number.isFinite(data.sortOrder) ? Math.max(0, Math.min(9999, Math.trunc(data.sortOrder))) : 0,
      enabled: Boolean(data.enabled),
    })
    if (job !== generation) return
    editing.value = null; feedback.value = '附加服务已保存'
    await load()
  } catch (e) {
    if (job === generation) error.value = e?.response?.data?.msg || e?.message || '附加服务保存失败，请刷新后重试'
  } finally {
    busy.value = false
  }
}

async function remove(row) {
  const job = generation
  if (busy.value) return
  busy.value = true; error.value = ''; feedback.value = ''
  try {
    await deleteProductAddon(props.productId, row.id, row.revision)
    if (job !== generation) return
    if (editing.value?.id === row.id) editing.value = null
    feedback.value = '已删除附加服务'
    await load()
  } catch (e) {
    if (job === generation) error.value = e?.response?.data?.msg || e?.message || '删除失败，请重试'
  } finally {
    busy.value = false
  }
}

function reload() { editing.value = null; feedback.value = ''; void load() }
</script>

<template>
  <section class="addon-editor" aria-labelledby="addon-editor-title">
    <div class="addon-heading">
      <h2 id="addon-editor-title">附加服务（可选加价项）</h2>
      <el-button :disabled="busy || pending" @click="reload">重新加载</el-button>
      <el-button type="primary" :disabled="busy || pending || rows.length >= 30" @click="edit()">新增附加服务</el-button>
    </div>
    <p v-if="error" role="alert" class="addon-alert">{{ error }}</p>
    <p v-if="feedback" role="status" class="addon-status">{{ feedback }}</p>
    <p v-if="!pending && !rows.length && !editing && !error" class="addon-empty">
      暂无附加服务，可添加如“全程语音指挥”“加急优先派单”“战绩录屏”等可选加价项。
    </p>
    <div v-loading="pending" class="addon-list">
      <article v-for="row in rows" :key="row.id" class="addon-row">
        <div class="addon-main">
          <strong>{{ row.name }}</strong>
          <small v-if="row.description">{{ row.description }}</small>
        </div>
        <span class="addon-price">+¥{{ Number(row.price).toFixed(2) }}</span>
        <span class="addon-state" :class="{ off: !row.enabled }">{{ row.enabled ? '启用' : '已停用' }}</span>
        <el-button :disabled="busy || pending" :aria-label="'编辑附加服务 ' + row.name" @click="edit(row)">编辑</el-button>
        <el-button type="danger" plain :disabled="busy || pending" :aria-label="'删除附加服务 ' + row.name" @click="remove(row)">删除</el-button>
      </article>
    </div>
    <el-form v-if="editing" label-position="top" class="addon-form" @submit.prevent="save">
      <el-form-item label="服务名称" required>
        <el-input v-model="editing.name" :disabled="busy" maxlength="80" placeholder="例如：加急优先排单 / 语音指挥" aria-label="附加服务名称" />
      </el-form-item>
      <el-form-item label="加价金额（元）" required>
        <el-input-number v-model="editing.price" :disabled="busy" :min="0" :max="100000" :precision="2" aria-label="加价金额" />
      </el-form-item>
      <el-form-item label="简要说明（选填）">
        <el-input v-model="editing.description" :disabled="busy" maxlength="200" placeholder="买家在商品页与结算页可见" aria-label="附加服务说明" />
      </el-form-item>
      <div class="addon-inline">
        <el-form-item label="排序（越小越靠前）">
          <el-input-number v-model="editing.sortOrder" :disabled="busy" :min="0" :max="9999" :precision="0" />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="editing.enabled" :disabled="busy" aria-label="启用附加服务" />
        </el-form-item>
      </div>
      <div class="addon-heading">
        <el-button type="primary" :loading="busy" native-type="submit" @click.prevent="save">保存附加服务</el-button>
        <el-button :disabled="busy" @click="editing = null; error = ''">取消</el-button>
      </div>
    </el-form>
  </section>
</template>

<style scoped>
.addon-editor { border-top: 1px solid var(--el-border-color); margin-top: 24px; padding-top: 20px; display: grid; gap: 12px; }
.addon-heading, .addon-row { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; }
.addon-heading h2 { margin: 0; margin-right: auto; font-size: 18px; }
.addon-empty { margin: 0; color: var(--el-text-color-secondary); font-size: 13px; }
.addon-alert { margin: 0; color: var(--el-color-danger); }
.addon-status { margin: 0; color: var(--el-color-success); }
.addon-row { padding: 10px 0; border-bottom: 1px solid var(--el-border-color-light); }
.addon-main { flex: 1 1 14ch; display: grid; gap: 2px; min-width: 0; }
.addon-main strong { overflow-wrap: anywhere; }
.addon-main small { color: var(--el-text-color-secondary); font-size: 12px; }
.addon-price { font-weight: 700; color: var(--el-color-primary); font-variant-numeric: tabular-nums; }
.addon-state { font-size: 12px; color: var(--el-color-success); }
.addon-state.off { color: var(--el-text-color-secondary); }
.addon-form { max-width: 520px; margin-top: 8px; }
.addon-inline { display: flex; flex-wrap: wrap; gap: 16px; align-items: flex-start; }
</style>
