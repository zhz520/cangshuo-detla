<template>
  <div class="page-container">
    <el-card>
      <template #header>
        <div class="card-header"><span>轮播图管理</span>
          <div class="banner-actions"><el-button type="primary" @click="openDialog()">新增</el-button><GridListToggle admin v-if="list.length" v-model="view" /></div>
        </div>
      </template>
      <div v-loading="loading" :aria-busy="loading">
        <ul v-if="list.length" ref="container" class="banner-items" :data-view="view" aria-label="轮播图列表">
          <li v-for="row in list" :key="row.id" :data-morph-key="row.id" class="banner-item">
            <div class="banner-cover" data-morph-cover>
              <el-image lazy :src="thumbnailUrl(row.imageUrl,320)" :alt="row.title || '轮播图'" fit="contain" :preview-src-list="[row.imageUrl]" preview-teleported />
            </div>
            <div class="banner-details">
              <strong>{{ row.title || '未命名轮播图' }}</strong>
              <span>ID {{ row.id }} · 排序 {{ row.sortOrder }} · {{ row.status === 1 ? '显示' : '隐藏' }}</span>
              <span>{{ !row.linkValue || row.linkType === 'none' ? '放大图片' : row.linkType === 'product' ? '跳转商品' : '跳转链接' }}<template v-if="row.linkValue && row.linkType !== 'none'">：{{ row.linkValue }}</template></span>
            </div>
            <div class="banner-actions">
              <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
              <el-popconfirm title="确认删除？" @confirm="handleDelete(row.id)"><template #reference><el-button link type="danger">删除</el-button></template></el-popconfirm>
            </div>
          </li>
        </ul>
        <el-empty v-else-if="!loading" description="暂无轮播图" />
      </div>
      <Pagination :total="total" v-model:page="query.pageNum" v-model:limit="query.pageSize" @pagination="fetchData" />
    </el-card>
    <BannerPlaybackSettings :images="previewImages" @config-change="onBannerConfig" />
    <el-dialog v-model="dialogVisible" :title="editingId ? '编辑' : '新增'" width="500px" destroy-on-close>
      <el-form ref="formRef" :model="form" :rules="rules" label-width="80px">
        <el-form-item label="图片" prop="imageUrl">
          <div class="upload-field">
            <ImageUpload poster v-model="form.imageUrl" />
            <div class="link-tip ratio-guide">
              <strong>完整显示最佳比例：</strong>{{ bannerRatioHint }}
            </div>
            <div class="link-tip">标题、副标题和按钮只用于无障碍描述与跳转，不再叠加到轮播图上。</div>
          </div>
        </el-form-item>
        <el-form-item label="主标题"><el-input v-model="form.title" maxlength="100" placeholder="仅用于无障碍描述，不叠加到图片" /></el-form-item>
        <el-form-item label="副标题"><el-input v-model="form.subtitle" maxlength="200" placeholder="仅用于后台识别，不叠加到图片" /></el-form-item>
        <el-form-item label="按钮文字"><el-input v-model="form.buttonText" maxlength="30" placeholder="仅用于无障碍描述，不显示按钮" /></el-form-item>
        <el-form-item label="点击行为"><el-select v-model="form.linkType"><el-option label="放大图片" value="none" /><el-option label="跳转链接" value="url" /><el-option label="跳转商品" value="product" /></el-select></el-form-item>
        <el-form-item v-if="form.linkType !== 'none'" :label="form.linkType === 'product' ? '商品ID' : '链接'" prop="linkValue"><el-input v-model="form.linkValue" :placeholder="form.linkType === 'product' ? '填写商品ID' : 'https://网址 或 /pages/站内页面路径'" /><div class="link-tip">不填写跳转地址时，点击轮播图会放大图片。</div></el-form-item>
        <el-form-item label="排序"><el-input-number v-elastic-count v-model="form.sortOrder" :min="0" /></el-form-item>
        <el-form-item label="状态"><el-switch v-model="form.status" :active-value="1" :inactive-value="0" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="dialogVisible = false">取消</el-button><el-button type="primary" :loading="submitting" @click="handleSubmit">确定</el-button></template>
    </el-dialog>
  </div>
</template>
<script setup>
import GridListToggle from '../../../../contracts/GridListToggle.vue'
import { useGridListView } from '@/composables/useGridListView'
import { vElasticCount } from '@/utils/elastic-count.js'
import { ref, reactive, computed, onMounted } from 'vue'
import { getBannerList, addBanner, updateBanner, deleteBanner } from '@/api/system'
import { ElMessage } from 'element-plus'
import Pagination from '@/components/Pagination.vue'
import BannerPlaybackSettings from '@/components/BannerPlaybackSettings.vue'
import ImageUpload from '@/components/ImageUpload.vue'
import {thumbnailUrl} from '@/utils/image'
const { container, view } = useGridListView('list')
const loading = ref(false), list = ref([]), total = ref(0)
const bannerCfg = reactive({ aspectRatio: '2.35/1', imageFit: 'cover' })
const BANNER_RATIO_PRESETS = {
  '2.35/1': { label: '2.35:1', size: '1410×600 px（最低 940×400 px）' },
  '16/9': { label: '16:9', size: '1600×900 px（最低 960×540 px）' },
  '2/1': { label: '2:1', size: '1440×720 px（最低 960×480 px）' },
  '3/1': { label: '3:1', size: '1500×500 px（最低 1080×360 px）' },
  '4/3': { label: '4:3', size: '1200×900 px（最低 800×600 px）' }
}
const bannerRatioHint = computed(() => {
  if (bannerCfg.imageFit === 'auto') {
    return '当前为「按原图高度自适应」模式，任意横图均可完整无裁切显示（推荐宽度 ≥ 1200 px，同组轮播建议保持相同宽高比）。'
  }
  const spec = BANNER_RATIO_PRESETS[bannerCfg.aspectRatio] || BANNER_RATIO_PRESETS['2.35/1']
  const fitText = bannerCfg.imageFit === 'contain' ? '完整显示（无裁切）' : bannerCfg.imageFit === 'fill' ? '拉伸铺满' : '铺满裁切'
  return `当前容器宽高比为 ${spec.label}（${fitText}），推荐上传 ${spec.label} 横图，建议分辨率 ${spec.size}，可实现完整无裁切、无留边显示。`
})
function onBannerConfig(cfg) {
  if (!cfg) return
  if (cfg.aspectRatio) bannerCfg.aspectRatio = cfg.aspectRatio
  if (cfg.imageFit) bannerCfg.imageFit = cfg.imageFit
}
const previewImages = computed(() => list.value.filter(row => row.status === 1 && row.imageUrl).map(row => row.imageUrl))
const query = reactive({ pageNum: 1, pageSize: 10 })
const rules = { imageUrl: [{ required: true, message: '请上传图片', trigger: 'change' }], linkValue: [{ validator: (_rule, value, done) => {
  const link = String(value || '').trim()
  if (!link || form.linkType === 'none') return done()
  if (form.linkType === 'product') return /^\d+$/.test(link) ? done() : done(new Error('请填写数字商品ID'))
  if (/^\/pages(?:-player|-cs)?\/[\w/-]+(?:\?[^\s]*)?$/.test(link)) return done()
  try { const url = new URL(link); if (['http:', 'https:'].includes(url.protocol) && url.hostname && !url.username && !url.password) return done() } catch {}
  done(new Error('请填写有效的 http/https 链接或站内页面路径'))
}, trigger: 'blur' }] }
async function fetchData() { loading.value = true; try { const res = await getBannerList(query); list.value = res.data.records; total.value = Number(res.data.total) } finally { loading.value = false } }
const dialogVisible = ref(false), editingId = ref(null), submitting = ref(false), formRef = ref(null)
const defaultForm = { imageUrl: '', title: '', subtitle: '', buttonText: '', linkType: 'none', linkValue: '', sortOrder: 0, status: 1 }
const form = reactive({ ...defaultForm })
function openDialog(row) { editingId.value = row?.id || null; Object.assign(form, defaultForm, row || {}); if (!form.linkType) form.linkType = form.linkValue ? 'url' : 'none'; dialogVisible.value = true }
async function handleSubmit() { const valid = await formRef.value.validate().catch(() => false); if (!valid) return; submitting.value = true; try { const payload = { ...form, linkValue: form.linkType === 'none' ? '' : String(form.linkValue || '').trim() }; editingId.value ? await updateBanner({ ...payload, id: editingId.value }) : await addBanner(payload); ElMessage.success('操作成功'); dialogVisible.value = false; fetchData() } finally { submitting.value = false } }
async function handleDelete(id) { await deleteBanner(id); ElMessage.success('删除成功'); fetchData() }
onMounted(fetchData)
</script>
<style scoped>
.banner-items { display:grid;gap:12px;list-style:none;margin:0;padding:0; }
.banner-item { display:grid;grid-template-columns:clamp(68px,16%,150px) minmax(0,1fr) auto;align-items:center;gap:12px;padding:10px;border:1px solid var(--app-border);border-radius:12px;background:var(--app-surface); }
.banner-cover { aspect-ratio:2;min-width:0;overflow:hidden;border-radius:8px;background:var(--app-surface-soft); }
.banner-cover :deep(.el-image) { width:100%;height:100%; }
.banner-details { display:grid;gap:4px;min-width:0;overflow-wrap:anywhere;color:var(--el-text-color-secondary);font-size:.875rem; }
.banner-details strong { color:var(--app-text);font-size:1rem; }
.banner-actions { display:flex;align-items:center;gap:8px;flex-wrap:wrap; }
.banner-actions :deep(.el-button) { margin:0; }
.banner-items[data-view=grid] { grid-template-columns:repeat(auto-fill,minmax(min(100%,220px),1fr)); }
.banner-items[data-view=grid] .banner-item { grid-template-columns:minmax(0,1fr);align-content:start; }
@media(max-width:650px){
  .banner-items[data-view=list] .banner-item { grid-template-columns:76px minmax(0,1fr); }
  .banner-items[data-view=list] .banner-actions { grid-column:2; }
  .banner-actions :deep(button) { min-height:44px;min-width:44px; }
}
.banner-settings { margin-top:16px }.card-header { display: flex; justify-content: space-between; align-items: center; }.link-tip { font-size: 12px; color: #73777e; line-height: 1.6; margin-top: 6px; }</style>
