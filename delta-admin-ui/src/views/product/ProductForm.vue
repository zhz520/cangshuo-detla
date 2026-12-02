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
            <el-row :gutter="18">
              <el-col :span="12">
                <el-form-item label="商品名称" prop="name">
                  <el-input v-model="form.name" placeholder="请输入商品名称" />
                </el-form-item>
              </el-col>
              <el-col :span="12">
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
              </el-col>
            </el-row>
            <el-form-item label="副标题">
              <el-input v-model="form.subtitle" placeholder="简短卖点描述（选填）" maxlength="100" show-word-limit />
            </el-form-item>
            <h3 v-if="isH5" class="biz-field-heading">商品图片</h3>
            <el-form-item label="封面图" class="image-form-item">
              <div class="upload-field">
                <ImageUpload v-model="form.coverImage" />
                <span class="form-tip">商品封面推荐 16:9（建议 1600×900，最低 960×540），主体留在中间安全区。详情图默认 16:9 居中裁切，可单独设置。</span>
              </div>
            </el-form-item>
            <el-form-item label="商品图片" class="image-form-item">
              <div class="multi-images">
                <div v-for="(img, idx) in imageList" :key="idx" class="img-item">
                  <el-image lazy :src="thumbnailUrl(img,640)" fit="cover" class="product-image" :preview-src-list="imageList" :initial-index="idx" preview-teleported />
                  <el-button circle type="danger" size="small" class="img-del" @click="imageList.splice(idx, 1)">×</el-button>
                </div>
                <ImageUpload v-model="newImage" @update:model-value="onImageAdd" />
                <div class="form-tip" style="flex-basis:100%">最多 9 张；使用裁切时建议四边预留约 5% 安全区。</div>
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
            <el-form-item label="预计时长"><el-input v-model="form.serviceDuration" maxlength="80" clearable /></el-form-item>
            <el-form-item label="服务方式"><el-input v-model="form.serviceMethod" maxlength="160" clearable /></el-form-item>
            <el-form-item label="注意事项"><el-input v-model="form.serviceNotice" maxlength="300" clearable /></el-form-item>
            <el-form-item label="详情与须知">
              <div class="description-editor">
                <RichTextEditor v-model="form.detail" :rows="8" />
                <span class="form-tip">支持字号、颜色、对齐、列表、图片和链接；详情页「详情与须知」按此展示。</span>
              </div>
            </el-form-item>
          </div>
        </section>

        <section class="form-section">
          <div class="section-title">
            <strong>价格与规则</strong>
            <span>设置售价、平台抽成、限购和排序</span>
          </div>
          <div class="section-body">
            <el-row :gutter="18">
              <el-col :span="8">
                <el-form-item label="商品价格" prop="price">
                  <el-input-number v-model="form.price" :min="0" :precision="2" class="full-control" />
                </el-form-item>
              </el-col>
              <el-col :span="8">
                <el-form-item label="抽成比例">
                  <el-input-number v-model="form.commissionRate" :min="0" :max="1" :precision="2" :step="0.05" placeholder="默认" :controls="true" class="full-control" />
                </el-form-item>
              </el-col>
              <el-col :span="8">
                <el-form-item label="排序">
                  <el-input-number v-model="form.sortOrder" :min="0" class="full-control" />
                </el-form-item>
              </el-col>
            </el-row>
            <el-row :gutter="18">
              <el-col :span="12">
                <el-form-item label="限购周期">
                  <el-select v-model="form.perUserLimitType" class="full-control">
                    <el-option v-for="item in limitTypeOptions" :key="item.value" :label="item.label" :value="item.value" />
                  </el-select>
                </el-form-item>
              </el-col>
              <el-col :span="12">
                <div class="inline-tip">抽成比例填 0.2 表示 20%，留空则使用系统默认比例。</div>
              </el-col>
            </el-row>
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
      <p v-else-if="!isEdit" class="inline-tip">保存商品后，可在编辑页设置规格、价格和库存。</p>
    </el-card>
  </div>
</template>
<script setup>
import LoadFeedback from '@/components/LoadFeedback.vue'
import { ref, reactive, onMounted, computed } from 'vue'
import { isH5Path } from '@/utils/h5-route'
import { useRoute, useRouter } from 'vue-router'
import { getProductDetail, addProduct, updateProduct, getCategoryTree, getRecommendCategories } from '@/api/product'
import { ElMessage } from 'element-plus'
import ImageUpload from '@/components/ImageUpload.vue'
import RichTextEditor from '@/components/RichTextEditor.vue'
import ProductSkuEditor from './ProductSkuEditor.vue'
import ProductDetailMediaEditor from '@/components/ProductDetailMediaEditor.vue'
import { useSiteStore } from '@/stores/site'
import { thumbnailUrl } from '@/utils/image'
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
  perUserLimitType: 0, detailMedia: '', cardMedia: ''
})
const imageList = ref([])
const newImage = ref('')
const rules = {
  name: [{ required: true, message: '请输入商品名称', trigger: 'blur' }],
  categoryId: [{ required: true, message: '请选择分类', trigger: 'change' }],
  price: [{ required: true, message: '请输入商品价格', trigger: 'change' }]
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
    Object.assign(form, {
      name: p.name, subtitle: p.subtitle || '', categoryId: p.categoryId, coverImage: p.coverImage || '',
      serviceContent: p.serviceContent || '', serviceDuration: p.serviceDuration || '', serviceMethod: p.serviceMethod || '', serviceNotice: p.serviceNotice || '', detail: p.detail || p.description || '', price: p.price ?? null,
      status: p.status ?? 1, sortOrder: p.sortOrder || 0, isRecommend: p.isRecommend || 0,
      recommendCategoryId: p.recommendCategoryId ?? null, commissionRate: p.commissionRate ?? null,
      perUserLimitType: normalizePerUserLimitType(p), detailMedia: p.detailMedia ?? '', cardMedia: p.cardMedia ?? ''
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
async function handleSubmit() {
  if (!detailReady.value || pageLoading.value || submitting.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  submitting.value = true
  try {
    const product = { ...form, description: form.detail, perUserLimitType: Number(form.perUserLimitType ?? 0), images: imageList.value.join(',') }
    if (isEdit.value) product.id = Number(route.params.id)
    isEdit.value ? await updateProduct(product) : await addProduct(product)
    ElMessage.success('操作成功')
    router.push('/product/list')
  } finally { submitting.value = false }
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
.product-form-card {
  overflow: visible;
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
  max-width: 1180px;
}

.form-section {
  border: 1px solid #e6e7e9;
  border-radius: 8px;
  background: #fff;
  overflow: hidden;
}

.form-section + .form-section {
  margin-top: 16px;
}

.section-title {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  border-bottom: 1px solid #eeeff1;
  background: #f7f8f9;
}

.section-title strong {
  color: #17191c;
  font-size: 15px;
}

.section-title span {
  color: #73777e;
  font-size: 13px;
}

.section-body {
  padding: 18px 18px 2px;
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
  align-items: flex-start;
  gap: 14px;
}

.description-editor {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 100%;
  min-width: 0;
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
