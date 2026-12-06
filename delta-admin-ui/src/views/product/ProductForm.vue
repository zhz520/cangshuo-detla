<template>
  <div class="page-container" :class="{ 'biz-product-editor': isH5 }">
    <el-card class="product-form-card">
      <template v-if="!isH5" #header>
        <div class="card-header product-form-header">
          <div>
            <span>{{ isEdit ? '编辑商品' : '新增商品' }}</span>
            <p>{{ isEdit ? '调整商品信息、价格规则和前端展示状态' : '填写商品基础资料，设置价格、展示和限购规则' }}</p>
          </div>
        </div>
      </template>
      <LoadFeedback shape="detail" :loading="pageLoading" label="商品资料" />
      <el-form v-if="!pageLoading && detailReady" ref="formRef" :model="form" :rules="rules" label-width="112px" class="product-form">
        <section class="form-section">
          <div class="section-title">
            <strong>基础信息</strong>
            <span>用户端展示的名称、分类、图片和详情内容</span>
          </div>
          <div class="section-body">
            <div class="field-grid two-col">
              <el-form-item label="商品名称" prop="name">
                <el-input v-model="form.name" placeholder="请输入商品名称" />
              </el-form-item>
              <el-form-item label="分类" prop="categoryId">
                <el-tree-select
                  v-model="form.categoryId"
                  :data="categoryTree"
                  :props="{ label: 'name', value: 'id', children: 'children' }"
                  :render-after-expand="false"
                  check-strictly
                  placeholder="选择子分类"
                  node-key="id"
                  class="full-control"
                >
                  <template #default="{ data }">
                    <span :class="{ 'is-parent-node': !data.parentId }">{{ data.name }}</span>
                    <el-tag v-if="!data.parentId" size="small" type="info" style="margin-left:6px">父分类</el-tag>
                  </template>
                </el-tree-select>
              </el-form-item>
            </div>
            <el-form-item label="副标题">
              <el-input v-model="form.subtitle" placeholder="简短卖点描述（选填）" maxlength="100" show-word-limit />
            </el-form-item>
            <h3 v-if="isH5" class="biz-field-heading">商品图片</h3>
            <el-form-item label="封面图" class="image-form-item">
              <div class="upload-field">
                <ImageUpload poster v-model="form.coverImage" />
                <div class="upload-guide">
                  <strong>商品封面推荐 16:9（建议 1600×900，最低 960×540）</strong>
                  <span class="form-tip">{{ coverRatioHint }}</span>
                </div>
              </div>
            </el-form-item>
            <el-form-item label="商品图片" class="image-form-item">
              <div class="multi-images">
                <div v-for="(img, idx) in imageList" :key="idx" class="img-item">
                  <el-image lazy :src="thumbnailUrl(img,640)" fit="cover" class="product-image" :preview-src-list="imageList" :initial-index="idx" preview-teleported />
                  <el-button circle type="danger" size="small" class="img-del" @click="imageList.splice(idx, 1)">×</el-button>
                </div>
                <ImageUpload poster v-model="newImage" @update:model-value="onImageAdd" />
                <div class="form-tip" style="flex-basis:100%">详情图默认 16:9 居中裁切，可单独设置。当前最佳完整显示比例：{{ detailRatioHint }}（最多 9 张）。</div>
              </div>
            </el-form-item>
            <el-form-item label="详情图展示">
              <ProductDetailMediaEditor v-model="form.detailMedia" inherit :disabled="submitting"
                :default-value="site.productDetailMedia" :image="form.coverImage || imageList[0]" />
            </el-form-item>
            <el-form-item label="预览卡片图适应模式">
              <ProductDetailMediaEditor v-model="form.cardMedia" inherit card :disabled="submitting"
                :default-value="site.productCardMedia" :image="form.coverImage" />
            </el-form-item>
            <h3 v-if="isH5" class="biz-field-heading">商品详情</h3>
            <el-form-item label="服务内容">
              <el-input v-model="form.serviceContent" type="textarea" :rows="2" maxlength="120" show-word-limit placeholder="例如：全程陪玩、指定段位、语音沟通" />
              <span class="form-tip">详情页「服务内容」一栏使用这段短说明，纯文本，最多 120 字。</span>
            </el-form-item>
            <div class="field-grid two-col">
              <el-form-item label="预计时长"><el-input v-model="form.serviceDuration" maxlength="80" clearable placeholder="例如：60 分钟 / 3 局" /></el-form-item>
              <el-form-item label="服务方式"><el-input v-model="form.serviceMethod" maxlength="160" clearable placeholder="例如：游戏内组队 + 语音" /></el-form-item>
            </div>
            <el-form-item label="注意事项"><el-input v-model="form.serviceNotice" maxlength="300" clearable placeholder="选填，补充说明下单前需注意的条件" /></el-form-item>
            <el-form-item label="详情与须知">
              <div class="description-editor">
                <RichTextEditor poster v-model="form.detail" :rows="8" />
                <span class="form-tip">支持字号、颜色、对齐、列表、图片和链接；详情页「详情与须知」按此展示。</span>
              </div>
            </el-form-item>
            <el-form-item label="下单前弹窗提示" prop="preOrderNotice" class="notice-field">
              <div class="description-editor">
                <RichTextEditor v-model="form.preOrderNotice" product-notice :show-source="false" label="下单前弹窗提示" />
                <span class="form-tip">留空不弹窗；使用自定义颜色时，请检查浅色与暗色主题下的可读性。</span>
              </div>
            </el-form-item>
          </div>
        </section>

        <section class="form-section">
          <div class="section-title">
            <strong>价格与库存</strong>
            <span>设置售价、下单数量和展示销量；规格库存见下方规格设置</span>
          </div>
          <div class="section-body">
            <div class="field-grid three-col">
              <el-form-item label="商品价格" prop="price">
                <el-input-number v-model="form.price" :min="0" :precision="2" class="full-control" />
              </el-form-item>
              <el-form-item label="抽成比例">
                <el-input-number v-model="form.commissionRate" :min="0" :max="1" :precision="2" :step="0.05" placeholder="默认" :controls="true" class="full-control" />
              </el-form-item>
              <el-form-item label="排序">
                <el-input-number v-elastic-count v-model="form.sortOrder" :min="0" class="full-control" />
              </el-form-item>
            </div>
            <div class="field-grid two-col">
              <el-form-item label="限购周期">
                <el-select v-model="form.perUserLimitType" class="full-control">
                  <el-option v-for="item in limitTypeOptions" :key="item.value" :label="item.label" :value="item.value" />
                </el-select>
              </el-form-item>
              <div class="inline-tip tip-aligned">抽成比例填 0.2 表示 20%，留空则使用系统默认比例。</div>
            </div>
            <div class="rule-grid">
              <el-form-item label="最小下单数量" prop="minOrderQuantity">
                <el-input-number v-model="form.minOrderQuantity" :min="1" :max="MAX_RULE_INT" :precision="0" :controls="false" class="full-control" />
              </el-form-item>
              <el-form-item label="最大下单数量" prop="maxOrderQuantity">
                <el-input-number v-model="form.maxOrderQuantity" :min="0" :max="MAX_RULE_INT" :precision="0" :controls="false" class="full-control" />
                <span class="form-tip">0 为不限</span>
              </el-form-item>
              <el-form-item label="基础展示销量" prop="virtualSales">
                <el-input-number v-model="form.virtualSales" :min="0" :max="MAX_RULE_INT" :precision="0" :controls="false" class="full-control" />
                <span class="form-tip">只影响买家看到的销量，不计入经营报表。</span>
              </el-form-item>
              <el-form-item label="显示商品销量">
                <el-switch v-model="form.showSales" aria-label="显示商品销量" />
              </el-form-item>
            </div>
          </div>
        </section>

        <section class="form-section">
          <div class="section-title"><strong>营销玩法</strong></div>
          <div class="section-body">
            <el-form-item label="是否开启涨价">
              <el-switch v-model="form.priceHikeEnabled" active-text="是" inactive-text="否" aria-label="是否开启涨价" />
            </el-form-item>
            <template v-if="form.priceHikeEnabled">
              <div class="rule-grid">
                <el-form-item label="每阶触发销量" prop="priceHikeStepSales">
                  <el-input-number v-model="form.priceHikeStepSales" :min="1" :max="MAX_RULE_INT" :precision="0" :controls="false" class="full-control" />
                </el-form-item>
                <el-form-item label="每次涨价金额" prop="priceHikeAmount">
                  <el-input-number v-model="form.priceHikeAmount" :min="0.01" :max="MAX_RULE_PRICE" :precision="2" :controls="false" class="full-control" />
                </el-form-item>
                <el-form-item label="最高封顶价" prop="priceHikeCap">
                  <el-input-number v-model="form.priceHikeCap" :min="0.01" :max="MAX_RULE_PRICE" :precision="2" :controls="false" class="full-control" />
                </el-form-item>
              </div>
              <p v-if="pricePreview !== null" class="inline-tip" aria-live="polite">基础价预览：¥{{ pricePreview }}（按当前真实销量，不含规格和优惠，仅供参考）</p>
              <p v-else class="form-tip">填写完整参数后可预览。实际价格以服务端报价为准。</p>
            </template>
            <el-form-item label="开启转盘抽奖">
              <el-switch v-model="form.luckyWheelEnabled" aria-label="开启转盘抽奖" />
            </el-form-item>
            <el-form-item v-if="form.luckyWheelEnabled" label="转盘活动" prop="luckyWheelId">
              <el-select v-model="form.luckyWheelId" :loading="activitiesLoading" class="full-control" placeholder="选择转盘活动" @visible-change="loadActivities">
                <el-option v-for="activity in activityOptions" :key="activity.id" :label="activity.name + (activity.enabled ? '' : '（停用或不可用）')" :value="activity.id" :disabled="!activity.enabled" />
                <template v-if="moreActivities" #footer>
                  <el-button size="small" :loading="activitiesLoading" @click="loadActivities(true, true)">加载更多活动</el-button>
                </template>
              </el-select>
              <span v-if="activitiesError" class="form-tip">{{ activitiesError }}</span>
              <router-link v-else-if="!activitiesLoading && !activities.length" :to="isH5 ? h5Path('/marketing/lucky-wheel') : '/marketing/lucky-wheel'" class="form-tip">暂无活动，前往配置</router-link>
            </el-form-item>
          </div>
        </section>

        <section class="form-section">
          <div class="section-title">
            <strong>展示设置</strong>
            <span>控制商品上下架和首页推荐展示</span>
          </div>
          <div class="section-body compact">
            <el-row :gutter="18">
              <el-col :span="8">
                <el-form-item label="状态">
                  <el-switch v-model="form.status" :active-value="1" :inactive-value="0" active-text="上架" inactive-text="下架" />
                </el-form-item>
              </el-col>
              <el-col :span="8">
                <el-form-item label="推荐">
                  <el-switch v-model="form.isRecommend" :active-value="1" :inactive-value="0" />
                </el-form-item>
              </el-col>
              <el-col :span="8" v-if="form.isRecommend === 1">
                <el-form-item label="热门分类">
                  <el-select v-model="form.recommendCategoryId" placeholder="选择热门分类" clearable class="full-control">
                    <el-option v-for="c in recommendCategories" :key="c.id" :label="c.name" :value="c.id" />
                  </el-select>
                </el-form-item>
              </el-col>
            </el-row>
            <div v-if="form.isRecommend === 1" class="inline-tip">不选热门分类时，商品会出现在「全部」；选择后会在首页对应 Tab 展示。</div>
          </div>
        </section>

        <div class="form-actions">
          <el-button @click="$router.back()">取消</el-button>
          <el-button type="primary" :loading="submitting" @click="handleSubmit">{{ isH5 ? '保存商品' : '提交' }}</el-button>
        </div>
      </el-form>
      <ProductSkuEditor v-if="isEdit && detailReady" :key="route.params.id" :product-id="String(route.params.id)" />
      <ProductAddonEditor v-if="isEdit && detailReady" :key="'addon-' + route.params.id" :product-id="String(route.params.id)" />
      <p v-else-if="!isEdit" class="inline-tip">保存商品后，可在编辑页设置规格、库存和附加服务。</p>
    </el-card>
  </div>
</template>
<script setup>
import { vElasticCount } from '@/utils/elastic-count.js'
import LoadFeedback from '@/components/LoadFeedback.vue'
import { ref, reactive, onMounted, computed, watch } from 'vue'
import { h5Path, isH5Path } from '@/utils/h5-route'
import { useRoute, useRouter } from 'vue-router'
import { getProductDetail, addProduct, updateProduct, getCategoryTree, getRecommendCategories } from '@/api/product'
import { ElMessage } from 'element-plus'
import ImageUpload from '@/components/ImageUpload.vue'
import RichTextEditor from '@/components/RichTextEditor.vue'
import ProductSkuEditor from './ProductSkuEditor.vue'
import ProductAddonEditor from './ProductAddonEditor.vue'
import ProductDetailMediaEditor from '@/components/ProductDetailMediaEditor.vue'
import { useSiteStore } from '@/stores/site'
import { thumbnailUrl } from '@/utils/image'
import { sanitizeProductNotice } from '@/utils/rich-text'
import { getWheelActivities } from '@/api/lucky-wheel'
import { MAX_RULE_INT, MAX_RULE_PRICE, productRuleFields, productRuleErrors, previewHike } from './product-rules.mjs'
const route = useRoute(), router = useRouter()
const isH5 = computed(() => isH5Path(route.path))
const site = useSiteStore()
const isEdit = computed(() => !!route.params.id)
const detailReady = ref(!isEdit.value)
const pageLoading = ref(isEdit.value), submitting = ref(false), formRef = ref(null), categoryTree = ref([]), recommendCategories = ref([])
const limitTypeOptions = [
  { label: '不限购', value: 0 },
  { label: '永久限购一次', value: 1 },
  { label: '一日限购一次', value: 4 },
  { label: '一周限购一次', value: 2 },
  { label: '一月限购一次', value: 3 }
]
const form = reactive({
  name: '', subtitle: '', categoryId: null, coverImage: '', serviceContent: '', serviceDuration: '', serviceMethod: '', serviceNotice: '', detail: '',
  price: null, status: 1, sortOrder: 0, isRecommend: 0, recommendCategoryId: null, commissionRate: null,
  perUserLimitType: 0, detailMedia: '', cardMedia: '', ...productRuleFields()
})
const realSales = ref(isEdit.value ? null : 0)
const pricePreview = computed(() => previewHike(form, realSales.value))
const MEDIA_RATIO_GUIDES = {
  '16:9': { ratio: '16:9', size: '1600×900 px（最低 960×540 px）' },
  '1:1': { ratio: '1:1', size: '1080×1080 px（最低 720×720 px）' },
  '4:3': { ratio: '4:3', size: '1440×1080 px（最低 960×720 px）' },
  '3:4': { ratio: '3:4', size: '1080×1440 px（最低 720×960 px）' },
  '9:16': { ratio: '9:16', size: '1080×1920 px（最低 720×1280 px）' }
}
function parseMediaSetting(raw) {
  if (!raw) return null
  if (typeof raw === 'object') return raw
  try { return JSON.parse(raw) } catch { return null }
}
const coverRatioHint = computed(() => {
  const cfg = parseMediaSetting(form.cardMedia) || parseMediaSetting(site.productCardMedia)
  if (cfg?.mode === 'original') {
    return '当前卡片为原图自适应模式（完整不裁切，建议宽度 ≥ 1080 px）；分类列表视图为 1:1 缩略图，请将核心主体置于画面居中。'
  }
  if (cfg?.mode === 'custom' && cfg.ratio && MEDIA_RATIO_GUIDES[cfg.ratio]) {
    const g = MEDIA_RATIO_GUIDES[cfg.ratio]
    return `当前卡片自定义比例 ${g.ratio}，推荐上传 ${g.ratio} 图片（建议 ${g.size}）完整无裁切显示；分类列表为 1:1 居中安全区。`
  }
  return '首页网格卡片为 16:9（推荐 1600×900 px，最低 960×540 px，可完整无裁切显示），分类列表为 1:1 正方形裁切，请把主体放在画面居中 1:1 安全区。'
})
const detailRatioHint = computed(() => {
  const cfg = parseMediaSetting(form.detailMedia) || parseMediaSetting(site.productDetailMedia)
  if (cfg?.mode === 'original') {
    return '当前详情图为原图自适应模式，任意比例均可完整无裁切显示（推荐宽度 ≥ 1080 px，多图建议保持一致比例）'
  }
  if (cfg?.mode === 'contain') {
    return '当前为完整显示（不裁切），推荐 16:9（1600×900 px）以填满容器无留白'
  }
  if (cfg?.mode === 'custom' && cfg.ratio && MEDIA_RATIO_GUIDES[cfg.ratio]) {
    const g = MEDIA_RATIO_GUIDES[cfg.ratio]
    return `当前详情图比例 ${g.ratio}，推荐上传 ${g.ratio} 图片（建议 ${g.size}）实现完整无裁切显示`
  }
  return '默认展示比例 16:9，推荐上传 16:9 横图（建议 1600×900 px，最低 960×540 px）实现完整无裁切显示；底部缩略图为 1:1 预览'
})
const activities = ref([]), activitiesLoading = ref(false), activitiesError = ref(''), moreActivities = ref(false)
const activityPageSize = 100
let activitiesReady = false
const activityOptions = computed(() => {
  const saved = form.luckyWheelId
  if (saved == null || activities.value.some(activity => activity.id === saved)) return activities.value
  return [...activities.value, { id: saved, name: '当前关联活动', enabled: false }]
})
async function loadActivities(active, append = false) {
  if (!active || activitiesLoading.value || (!append && activitiesReady && !activitiesError.value)) return
  activitiesLoading.value = true
  activitiesError.value = ''
  try {
    const { data } = await getWheelActivities({ size: activityPageSize, ...(append ? { beforeId: activities.value.at(-1)?.id } : {}) })
    if (!Array.isArray(data)) throw new Error('无法读取转盘活动')
    const rows = data.map(row => ({ ...row, id: String(row.id) }))
    activities.value = append ? [...activities.value, ...rows] : rows
    moreActivities.value = rows.length >= activityPageSize
    activitiesReady = true
  } catch (error) { activitiesError.value = error.message || '读取活动失败，重新打开列表可重试' }
  finally { activitiesLoading.value = false }
}
watch(() => form.luckyWheelEnabled, loadActivities)
const imageList = ref([])
const newImage = ref('')
const rules = {
  name: [{ required: true, message: '请输入商品名称', trigger: 'blur' }],
  categoryId: [{ required: true, message: '请选择分类', trigger: 'change' }],
  price: [{ required: true, message: '请输入商品价格', trigger: 'change' }],
  preOrderNotice: [{ max: 32000, message: '下单前弹窗提示内容过长', trigger: 'blur' }]
}
for (const field of ['minOrderQuantity', 'maxOrderQuantity', 'virtualSales', 'priceHikeStepSales', 'priceHikeAmount', 'priceHikeCap', 'luckyWheelId']) {
  rules[field] = [{ trigger: 'change', validator() {
    const message = productRuleErrors(form)[field]
    return message ? Promise.reject(new Error(message)) : Promise.resolve()
  } }]
}
function onImageAdd(url) {
  if (url) { imageList.value.push(url); newImage.value = '' }
}
function normalizePerUserLimitType(product) {
  const type = Number(product?.perUserLimitType)
  return [0, 1, 2, 3, 4].includes(type)
    ? type
    : (product?.perUserLimitEnabled === 1 ? 1 : 0)
}
async function loadDetail() {
  if (!route.params.id) return
  pageLoading.value = true
  try {
    const res = await getProductDetail(route.params.id)
    const data = res.data
    const p = data.product || data
    realSales.value = p.effectiveSales ?? p.realSales ?? null
    const productRules = productRuleFields(p)
    Object.assign(form, {
      name: p.name, subtitle: p.subtitle || '', categoryId: p.categoryId, coverImage: p.coverImage || '',
      serviceContent: p.serviceContent || '', serviceDuration: p.serviceDuration || '', serviceMethod: p.serviceMethod || '', serviceNotice: p.serviceNotice || '', detail: p.detail || p.description || '', price: p.price ?? null,
      status: p.status ?? 1, sortOrder: p.sortOrder || 0, isRecommend: p.isRecommend || 0,
      recommendCategoryId: p.recommendCategoryId ?? null, commissionRate: p.commissionRate ?? null,
      perUserLimitType: normalizePerUserLimitType(p), detailMedia: p.detailMedia ?? '', cardMedia: p.cardMedia ?? '',
      ...productRules, luckyWheelId: productRules.luckyWheelId == null ? null : String(productRules.luckyWheelId)
    })
    // 兼容旧数据里的 JSON 数组字符串，提交时统一改为逗号分隔字符串
    if (p.images) {
      try {
        const parsed = JSON.parse(p.images)
        imageList.value = Array.isArray(parsed) ? parsed : [p.images]
      } catch {
        imageList.value = p.images.split(',').filter(Boolean)
      }
    } else {
      imageList.value = []
    }
    detailReady.value = true
  } catch { /* The page read alert owns retry; never mount a default edit form on failure. */ }
  finally { pageLoading.value = false }
}
// 详情未就绪不允许保存；提交时清洗下单须知，关闭转盘则清除商品与活动的关联。
async function handleSubmit() {
  if (!detailReady.value || pageLoading.value || submitting.value) return
  submitting.value = true
  try {
    const valid = await formRef.value.validate().catch(() => false)
    if (!valid) {
      formRef.value.$el.querySelector('.el-form-item.is-error :is(input, select, [contenteditable="true"])')?.focus()
      return
    }
    const product = { ...form, preOrderNotice: sanitizeProductNotice(form.preOrderNotice) || null, description: form.detail, perUserLimitType: Number(form.perUserLimitType ?? 0), images: imageList.value.join(',') }
    if (!product.luckyWheelEnabled) product.luckyWheelId = null
    if (isEdit.value) product.id = Number(route.params.id)
    isEdit.value ? await updateProduct(product) : await addProduct(product)
    ElMessage.success('操作成功')
    router.push(isH5.value ? h5Path('/product/list') : '/product/list')
  } catch { /* Request feedback keeps the draft intact. */ }
  finally { submitting.value = false }
}
function markParentsDisabled(nodes) {
  return nodes.map(n => ({
    ...n,
    disabled: !n.parentId,
    children: n.children?.length ? markParentsDisabled(n.children) : undefined
  }))
}

onMounted(async () => {
  void loadDetail()
  void site.fetchSiteConfig(true)
  try {
    const [catRes, recRes] = await Promise.all([getCategoryTree(), getRecommendCategories()])
    categoryTree.value = markParentsDisabled(catRes.data || [])
    recommendCategories.value = recRes.data || []
  } catch (e) { /* ignore */ }
})
</script>
<style scoped>
.page-container {
  width: 100%;
  max-width: 100%;
  min-width: 0;
  box-sizing: border-box;
}
.product-form-card {
  width: 100%;
  max-width: 100%;
  min-width: 0;
  overflow: visible;
  box-sizing: border-box;
}
.product-form-card :deep(.el-card__body) {
  min-width: 0;
  overflow-x: clip;
}
.product-form-header {
  align-items: flex-start;
}
.product-form-header p {
  margin-top: 4px;
  color: #73777e;
  font-size: 13px;
  font-weight: 400;
}
.product-form {
  width: 100%;
  max-width: 1060px;
  min-width: 0;
  box-sizing: border-box;
}
.product-form :deep(.el-form-item) {
  min-width: 0;
  margin-bottom: 18px;
}
.product-form :deep(.el-form-item__content) {
  min-width: 0;
  max-width: 100%;
}
.product-form :deep(.el-input),
.product-form :deep(.el-select),
.product-form :deep(.el-input-number) {
  max-width: 100%;
}
.field-grid {
  display: grid;
  gap: 0 20px;
  width: 100%;
  min-width: 0;
}
.field-grid > * { min-width: 0; }
.field-grid.two-col { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.field-grid.three-col { grid-template-columns: repeat(3, minmax(0, 1fr)); }
.tip-aligned { align-self: start; margin-top: 2px; }
.form-section {
  width: 100%;
  min-width: 0;
  border: 1px solid #e6e8ec;
  border-radius: 10px;
  background: #fff;
  overflow: hidden;
  box-sizing: border-box;
}
.form-section + .form-section {
  margin-top: 16px;
}
.section-title {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 12px;
  padding: 13px 18px;
  border-bottom: 1px solid #eef0f3;
  background: #f8f9fb;
}
.section-title strong {
  color: #17191c;
  font-size: 15px;
  font-weight: 650;
}
.section-title span {
  color: #73777e;
  font-size: 12.5px;
}
.section-body {
  padding: 18px 18px 4px;
  min-width: 0;
}
.section-body.compact {
  padding-bottom: 14px;
}
.full-control {
  width: 100%;
}
.image-form-item {
  align-items: flex-start;
}
.upload-field {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  gap: 16px 20px;
  width: 100%;
  padding: 14px 16px;
  border-radius: 10px;
  border: 1px solid #eceef2;
  background: #fafbfc;
  box-sizing: border-box;
}
.upload-guide {
  flex: 1 1 220px;
  display: grid;
  gap: 4px;
  align-content: start;
  min-width: 0;
}
.upload-guide strong {
  font-size: 13px;
  font-weight: 600;
  color: #2c313a;
}

.description-editor {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 100%;
  min-width: 0;
}
.rule-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 18px; }
.rule-grid > * { min-width: 0; }
:deep(.notice-field .el-form-item__content) { min-width: 0; }
@media (max-width: 768px) {
  .rule-grid { grid-template-columns: minmax(0, 1fr); }
  :deep(.rule-grid .el-input__wrapper), :deep(.rule-grid .el-switch) { min-height: 44px; }
}

.multi-images {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: flex-start;
  min-height: 92px;
}

.img-item {
  position: relative;
  width: 144px;
  height: 81px;
  border-radius: 8px;
  overflow: hidden;
  border: 1px solid #e6e7e9;
  background: #f7f8f9;
}

.product-image {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.img-del {
  position: absolute;
  top: 6px;
  right: 6px;
  width: 22px;
  height: 22px;
  min-height: 22px;
  padding: 0;
  box-shadow: 0 6px 14px rgba(23, 25, 28, 0.18);
}

.is-parent-node {
  font-weight: 600;
  color: #17191c;
}

.form-tip,
.inline-tip {
  color: #73777e;
  font-size: 12px;
  line-height: 1.7;
}

.form-tip {
  max-width: 320px;
  padding-top: 6px;
}

.inline-tip {
  min-height: 32px;
  display: flex;
  align-items: center;
  padding: 0 12px;
  border: 1px solid #e6e7e9;
  border-radius: 7px;
  background: #f7f8f9;
}

.form-actions {
  position: sticky;
  bottom: 0;
  z-index: 2;
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 18px;
  padding: 14px 18px;
  border: 1px solid #e6e7e9;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.94);
  box-shadow: 0 -10px 24px rgba(23, 25, 28, 0.06);
  backdrop-filter: blur(8px);
}

:deep(.el-form-item__label) {
  color: #555b63;
  font-weight: 600;
}

:deep(.el-textarea__inner) {
  min-height: 120px !important;
}

@media (max-width: 1100px) {
  .field-grid.two-col,
  .field-grid.three-col {
    grid-template-columns: minmax(0, 1fr);
  }
  :deep(.el-col-12),
  :deep(.el-col-8) {
    max-width: 100%;
    flex: 0 0 100%;
  }

  .upload-field {
    flex-direction: column;
  }
}
@media (max-width: 768px) {
  .section-title { flex-wrap: wrap; gap: 6px; padding: 12px; }
  .section-body { padding: 12px 12px 0; }
  .section-title span, .inline-tip, .form-tip { overflow-wrap: anywhere; word-break: break-word; }
  .form-actions { padding: 10px 12px calc(10px + var(--app-safe-bottom)); }
  .form-actions > .el-button { flex: 1; margin-left: 0; }
}
</style>
