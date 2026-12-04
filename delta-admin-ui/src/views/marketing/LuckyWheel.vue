<template>
  <main class="wheel-admin">
    <div class="wheel-tabs" role="group" aria-label="转盘管理">
      <button type="button" :aria-pressed="active === 'activities'" @click="switchTo('activities')">转盘活动</button>
      <button type="button" :aria-pressed="active === 'records'" @click="switchTo('records')">中奖记录</button>
    </div>

    <section v-if="active === 'activities' && !draft" class="wheel-panel">
      <header class="wheel-toolbar">
        <h2>转盘活动</h2>
        <el-button v-if="canWrite" type="primary" @click="openEditor()">新建活动</el-button>
      </header>
      <AsyncState :loading="activityState.loading" :error="activityState.error" :empty="!activities.length"
        empty-title="暂无转盘活动" @retry="loadActivities">
        <ul class="wheel-list">
          <li v-for="activity in activities" :key="activity.id" class="wheel-row">
            <div>
              <h3>{{ activity.name }}</h3>
              <p>{{ activity.enabled ? '已启用' : '已停用' }} · {{ activity.prizes?.length ?? 0 }} 个奖项 · 每人最多 {{ activity.maxChancesPerUser }} 次</p>
            </div>
            <el-button @click="openEditor(activity)">{{ canWrite ? '配置' : '查看' }}</el-button>
          </li>
        </ul>
        <el-button v-if="activityState.more" class="wheel-more" :loading="activityState.moreLoading" @click="loadMoreActivities">加载更多活动</el-button>
        <p v-if="activityState.moreError" role="alert" class="wheel-error">{{ activityState.moreError }}</p>
      </AsyncState>
    </section>

    <form v-if="active === 'activities' && draft" class="wheel-panel wheel-editor" novalidate @submit.prevent="save">
      <header class="wheel-toolbar"><h2 ref="editorHeading" tabindex="-1">{{ draft.id ? '活动配置' : '新建活动' }}</h2></header>
      <p v-if="submitted && issueCount" role="alert" class="wheel-error">还有 {{ issueCount }} 项需要修正</p>
      <fieldset :disabled="!canWrite || saving">
        <div class="wheel-fields">
          <label>活动名称<input v-model="draft.name" maxlength="100" :aria-invalid="Boolean(problem('name'))" />
            <small v-if="problem('name')" class="wheel-error">{{ problem('name') }}</small></label>
          <label>每人抽奖上限<input v-model.number="draft.maxChancesPerUser" type="number" min="1" :max="MAX_PERSON_CHANCES" step="1" :aria-invalid="Boolean(problem('maxChancesPerUser'))" />
            <small v-if="problem('maxChancesPerUser')" class="wheel-error">{{ problem('maxChancesPerUser') }}</small></label>
          <label class="wheel-checkbox"><input v-model="draft.enabled" type="checkbox" />启用活动</label>
          <label class="wheel-full">活动规则<textarea v-model="draft.rules" rows="3" maxlength="2000" /></label>
        </div>

        <header class="wheel-toolbar wheel-prize-header">
          <div><h3>奖品与概率</h3><p>按相对权重计算；缺货和发券失败的奖项以服务端处理结果为准。</p></div>
          <el-button v-if="canWrite" native-type="button" :disabled="draft.prizes.length >= MAX_PRIZES" @click="addPrize">添加奖品</el-button>
        </header>
        <p v-if="problem('prizes')" role="alert" class="wheel-error">{{ problem('prizes') }}</p>
        <ul class="wheel-list prize-list">
          <li v-for="(prize, i) in draft.prizes" :key="prize.key" class="prize-card">
            <header class="wheel-toolbar">
              <h4>奖项 {{ i + 1 }}</h4>
              <div v-if="canWrite" class="wheel-actions">
                <el-button native-type="button" :disabled="i === 0" :aria-label="`上移奖项 ${i + 1}`" @click="movePrize(i, -1)">上移</el-button>
                <el-button native-type="button" :disabled="i === draft.prizes.length - 1" :aria-label="`下移奖项 ${i + 1}`" @click="movePrize(i, 1)">下移</el-button>
                <el-button v-if="prize.type !== 'NONE'" native-type="button" :aria-label="`移除奖项 ${i + 1}`" @click="draft.prizes.splice(i, 1)">移除</el-button>
              </div>
            </header>
            <div class="wheel-fields">
              <label>奖品名称<input v-model="prize.name" maxlength="100" :aria-invalid="Boolean(prizeProblem(i, 'name'))" />
                <small v-if="prizeProblem(i, 'name')" class="wheel-error">{{ prizeProblem(i, 'name') }}</small></label>
              <label>奖品类型
                <select v-model="prize.type" :disabled="prize.id != null || prize.type === 'NONE'">
                  <option v-for="(label, type) in PRIZE_TYPES" :key="type" :value="type" :disabled="type === 'NONE' && prize.type !== 'NONE'">{{ label }}</option>
                </select>
              </label>
              <label v-if="prize.type === 'COUPON'">优惠券
                <select v-model="prize.couponId" :disabled="prize.id != null" :aria-invalid="Boolean(prizeProblem(i, 'couponId'))" @focus="loadCoupons">
                  <option value="" disabled>请选择</option>
                  <option v-if="prize.couponId && !coupons.some(row => String(row.id) === prize.couponId)" :value="prize.couponId">当前关联券 #{{ prize.couponId }}</option>
                  <option v-for="coupon in coupons" :key="coupon.id" :value="String(coupon.id)">{{ coupon.name }}</option>
                </select>
                <small v-if="prizeProblem(i, 'couponId') || couponError" class="wheel-error">{{ prizeProblem(i, 'couponId') || couponError }}</small>
              </label>
              <label>中奖权重<input v-model.number="prize.weight" type="number" min="0" :max="MAX_PRIZE_WEIGHT" step="1" :aria-invalid="Boolean(prizeProblem(i, 'weight'))" />
                <small v-if="prizeProblem(i, 'weight')" class="wheel-error">{{ prizeProblem(i, 'weight') }}</small></label>
              <label v-if="prize.type !== 'NONE'">总库存<input v-model.number="prize.totalStock" type="number" min="0" :max="MAX_PRIZE_STOCK" step="1" :aria-invalid="Boolean(prizeProblem(i, 'totalStock'))" />
                <small v-if="prize.remainingStock != null">当前剩余：{{ prize.remainingStock }}</small>
                <small v-if="prizeProblem(i, 'totalStock')" class="wheel-error">{{ prizeProblem(i, 'totalStock') }}</small></label>
              <label>奖品图标<input v-model="prize.icon" maxlength="500" placeholder="/file/ 图片地址（选填）" :aria-invalid="Boolean(prizeProblem(i, 'icon'))" />
                <small v-if="prizeProblem(i, 'icon')" class="wheel-error">{{ prizeProblem(i, 'icon') }}</small></label>
              <ImageUpload v-if="canWrite" :model-value="wheelIconPath.test(prize.icon) ? prize.icon : ''" :disabled="saving" @update:model-value="url => prize.icon = url" />
            </div>
            <div class="prize-odds">
              <progress max="100" :value="probability[i]" :aria-label="`奖项 ${i + 1} 的配置概率`" />
              <output>{{ probability[i].toFixed(2) }}%</output>
            </div>
          </li>
        </ul>
      </fieldset>
      <div class="wheel-actions">
        <el-button native-type="button" :disabled="saving" @click="closeEditor">{{ canWrite ? '取消' : '返回' }}</el-button>
        <el-button v-if="canWrite" type="primary" native-type="submit" :loading="saving">保存活动</el-button>
      </div>
    </form>

    <section v-if="active === 'records'" class="wheel-panel">
      <header class="wheel-toolbar">
        <h2>中奖记录</h2>
        <el-button :disabled="recordState.loading" @click="loadRecords">刷新</el-button>
      </header>
      <AsyncState :loading="recordState.loading" :error="recordState.error" :empty="!records.length" empty-title="暂无中奖记录" @retry="loadRecords">
        <ul class="wheel-list">
          <li v-for="record in records" :key="record.id" class="wheel-row record-row">
            <div>
              <h3>{{ record.prizeName || '奖品' }}</h3>
              <p>{{ PRIZE_TYPES[record.type] || record.type }} · {{ statusLabel(record) }}</p>
              <p v-if="record.userId != null || record.orderId != null">用户 #{{ record.userId ?? '—' }} · 来源订单 {{ record.orderNo || record.orderId || '—' }}</p>
              <p v-if="record.createdAt">{{ formatTime(record.createdAt) }}</p>
            </div>
            <el-button v-if="canWrite && isPendingPhysical(record)" type="primary" :disabled="fulfilling !== null" @click="confirmFulfill(record)">确认核销</el-button>
          </li>
        </ul>
        <el-button v-if="recordState.more" class="wheel-more" :loading="recordState.moreLoading" @click="loadMoreRecords">加载更多记录</el-button>
        <p v-if="recordState.moreError" role="alert" class="wheel-error">{{ recordState.moreError }}</p>
      </AsyncState>
    </section>
    <H5BottomSheet v-if="isH5" v-model="showFulfillSheet" title="确认实物核销">
      <p>请确认「{{ selectedRecord?.prizeName }}」已交付。核销后，记录将标为已发放。</p>
      <template #footer>
        <el-button :disabled="fulfilling != null" @click="showFulfillSheet = false">取消</el-button>
        <el-button type="primary" :loading="fulfilling != null" @click="submitFulfill(selectedRecord)">确认已交付</el-button>
      </template>
    </H5BottomSheet>
  </main>
</template>

<script setup>
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import AsyncState from '@/components/AsyncState.vue'
import ImageUpload from '@/components/ImageUpload.vue'
import H5BottomSheet from '@/components/h5/H5BottomSheet.vue'
import { getWheelActivities, saveWheelActivity, getWheelRecords, fulfillWheelPrize } from '@/api/lucky-wheel'
import { getCouponTemplates } from '@/api/marketing'
import { can, isDemoSession } from '@/utils/staff-permissions'
import { isH5Path } from '@/utils/h5-route'
import {
  PRIZE_TYPES, MAX_PRIZES, MAX_PERSON_CHANCES, MAX_PRIZE_WEIGHT, MAX_PRIZE_STOCK, wheelIconPath,
  newActivity, newPrize, editActivity, wheelErrors, wheelPayload, wheelProbability
} from './wheel-rules.mjs'

const canWrite = computed(() => can('system.manage') && !isDemoSession())
const route = useRoute()
const isH5 = computed(() => isH5Path(route.path))
const active = ref('activities'), draft = ref(null), editorHeading = ref(null)
const activities = ref([]), records = ref([]), coupons = ref([]), couponError = ref('')
const pageState = () => reactive({ loading: false, error: '', more: false, moreLoading: false, moreError: '' })
const activityState = pageState(), recordState = pageState()
activityState.loading = true
const saving = ref(false), fulfilling = ref(null), submitted = ref(false)
const showFulfillSheet = ref(false), selectedRecord = ref(null)
const issues = computed(() => draft.value ? wheelErrors(draft.value) : {})
const issueCount = computed(() => Object.keys(issues.value).length)
const probability = computed(() => wheelProbability(draft.value?.prizes || []))
let prizeKey = 0, couponRequest = false, couponsReady = false
const problem = field => submitted.value ? issues.value[field] : ''
const prizeProblem = (index, field) => problem(`prizes-${index}-${field}`)
const keyPrize = row => ({ ...row, key: ++prizeKey, originalTotalStock: row.totalStock })
const formatTime = value => String(value).replace('T', ' ').slice(0, 19)
const isPendingPhysical = row => row.type === 'PHYSICAL' && row.status === 'PENDING'
const statusLabel = row => row.type === 'NONE' ? '未中奖' : ({ PENDING: '待核销', FULFILLED: '已发放' })[row.status] || '状态未知'

const pageSize = 50
async function read(state, target, fetchRows, append = false) {
  if (state.moreLoading) return
  if (append) {
    state.moreLoading = true
    state.moreError = ''
  } else {
    state.loading = true
    state.error = ''
    state.moreError = ''
  }
  try {
    const { data } = await fetchRows({ size: pageSize, ...(append ? { beforeId: target.value.at(-1)?.id } : {}) })
    if (!Array.isArray(data)) throw new Error('读取失败：响应格式异常')
    target.value = append ? [...target.value, ...data] : data
    state.more = data.length >= pageSize
  } catch (cause) { state[append ? 'moreError' : 'error'] = cause.message || '读取失败，请重试' }
  finally { state[append ? 'moreLoading' : 'loading'] = false }
}
const loadActivities = () => read(activityState, activities, getWheelActivities)
const loadRecords = () => read(recordState, records, getWheelRecords)
const loadMoreActivities = () => read(activityState, activities, getWheelActivities, true)
const loadMoreRecords = () => read(recordState, records, getWheelRecords, true)
async function loadCoupons() {
  if (couponRequest || couponsReady) return
  couponRequest = true
  couponError.value = ''
  try {
    const { data } = await getCouponTemplates()
    coupons.value = Array.isArray(data) ? data : []
    couponsReady = true
  } catch { couponError.value = '优惠券加载失败，请重新聚焦选择框重试' }
  finally { couponRequest = false }
}
function switchTo(tab) {
  if (tab === active.value || saving.value) return
  active.value = tab
  if (tab === 'records' && !recordState.loading) void loadRecords()
}
async function openEditor(row) {
  if (!row && !canWrite.value) return
  submitted.value = false
  draft.value = row ? editActivity(row) : newActivity()
  draft.value.prizes = draft.value.prizes.map(keyPrize)
  await nextTick()
  editorHeading.value?.focus()
}
watch(() => draft.value?.prizes.some(prize => prize.type === 'COUPON'), enabled => { if (enabled) void loadCoupons() })
function closeEditor() { draft.value = null }
function movePrize(index, step) {
  const prizes = draft.value.prizes
  const next = index + step
  if (!canWrite.value || next < 0 || next >= prizes.length) return
  const [prize] = prizes.splice(index, 1)
  prizes.splice(next, 0, prize)
}
function addPrize() { if (canWrite.value && draft.value.prizes.length < MAX_PRIZES) draft.value.prizes.push(keyPrize(newPrize())) }
async function save(event) {
  if (!canWrite.value || saving.value || !draft.value) return
  submitted.value = true
  if (issueCount.value) {
    const form = event.currentTarget
    await nextTick()
    ;(form.querySelector('[aria-invalid="true"]') || editorHeading.value)?.focus()
    return
  }
  saving.value = true
  try {
    await saveWheelActivity(draft.value.id, wheelPayload(draft.value))
    closeEditor()
    ElMessage.success('转盘活动已保存')
    await loadActivities()
  } catch { /* Request feedback preserves the draft. */ }
  finally { saving.value = false }
}
async function confirmFulfill(record) {
  if (!canWrite.value || !isPendingPhysical(record) || fulfilling.value != null) return
  if (isH5.value) {
    selectedRecord.value = record
    showFulfillSheet.value = true
    return
  }
  try {
    await ElMessageBox.confirm('请确认奖品已交付。核销后，记录将标为已发放。', '确认实物核销', {
      confirmButtonText: '确认已交付', cancelButtonText: '取消', type: 'warning'
    })
    await submitFulfill(record)
  } catch { /* Cancelled. */ }
}
// 仅允许待履约的实物奖品核销；回执未确认是目标记录且已核销时，回读而不在本地标为完成。
async function submitFulfill(record) {
  if (!record || !canWrite.value || !isPendingPhysical(record) || fulfilling.value != null) return
  fulfilling.value = record.id
  try {
    const { data } = await fulfillWheelPrize(record.id)
    if (String(data?.id) !== String(record.id) || data.status !== 'FULFILLED') {
      showFulfillSheet.value = false
      await loadRecords()
      return
    }
    records.value = records.value.map(row => row.id === record.id ? data : row)
    showFulfillSheet.value = false
    ElMessage.success('奖品已核销')
  } catch { /* Handled by request feedback; do not mark the record fulfilled. */ }
  finally { fulfilling.value = null }
}
onMounted(loadActivities)
</script>

<style scoped>
.wheel-admin { min-width: 0; display: grid; gap: 12px; color: var(--h5-text, var(--el-text-color-primary)); }
.wheel-panel, .wheel-tabs { min-width: 0; padding: clamp(12px, 3vw, 20px); border-radius: var(--h5-radius, 14px); background: var(--h5-surface, var(--el-bg-color)); border: 1px solid var(--h5-line, var(--el-border-color-lighter)); }
.wheel-tabs { display: flex; gap: 6px; padding: 6px; justify-self: start; }
.wheel-tabs button { min-height: 44px; padding-inline: 14px; border: 1px solid transparent; border-radius: var(--h5-control-radius, 8px); background: transparent; color: inherit; font: inherit; cursor: pointer; }
.wheel-tabs button[aria-pressed="true"] { background: var(--h5-accent-soft, var(--el-color-primary-light-9)); border-color: var(--h5-line, var(--el-color-primary-light-7)); color: var(--h5-accent, var(--el-color-primary)); font-weight: 650; }
h2, h3, h4, p { margin: 0; overflow-wrap: anywhere; }
h2 { font-size: 17px; }
h3, h4 { font-size: 15px; }
p, small { color: var(--h5-muted, var(--el-text-color-secondary)); line-height: 1.5; font-size: 13px; }
.wheel-toolbar, .wheel-row { display: flex; gap: 10px; align-items: center; justify-content: space-between; flex-wrap: wrap; min-width: 0; }
.wheel-toolbar > div, .wheel-row > div { min-width: 0; }
.wheel-list { list-style: none; margin: 10px 0 0; padding: 0; display: grid; gap: 8px; min-width: 0; }
.wheel-row, .prize-card { padding: 12px; border: 1px solid var(--h5-line, var(--el-border-color-lighter)); border-radius: var(--h5-control-radius, 10px); }
.wheel-row p, .wheel-prize-header p { margin-top: 5px; }
.wheel-editor { display: grid; gap: 14px; }
fieldset { padding: 0; border: 0; margin: 0; min-width: 0; }
.wheel-fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; margin: 12px 0; }
.wheel-fields label { display: grid; gap: 4px; min-width: 0; align-content: start; font-size: 14px; }
.wheel-fields :is(input, select, textarea) { width: 100%; min-width: 0; min-height: 44px; box-sizing: border-box; padding: 8px; font: inherit; color: inherit; color-scheme: inherit; border: 1px solid var(--h5-line, var(--el-border-color)); border-radius: var(--h5-control-radius, 8px); background: var(--h5-surface, var(--el-bg-color)); }
.wheel-fields select option { background: var(--h5-surface, var(--el-bg-color)); }
.wheel-fields label.wheel-checkbox { display: flex; gap: 8px; min-height: 44px; align-items: center; }
.wheel-checkbox input { width: 20px; min-height: unset; height: 20px; accent-color: var(--h5-accent, var(--el-color-primary)); }
.wheel-full { grid-column: 1 / -1; }
.wheel-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.wheel-admin .el-button { min-height: 44px; min-width: 44px; margin: 0; }
.wheel-admin .wheel-more { margin-top: 12px; }
.wheel-error { color: var(--h5-red, var(--el-color-danger)); }
.prize-odds { display: flex; align-items: center; gap: 8px; font-variant-numeric: tabular-nums; }
.prize-odds progress { flex: 1; min-width: 0; height: 12px; accent-color: var(--h5-accent, var(--el-color-primary)); }
@media (max-width: 620px) { .wheel-fields { grid-template-columns: minmax(0, 1fr); } }
</style>
