<template>
  <figure class="preview" aria-label="轮播效果预览">
    <figcaption>{{ images.length ? '轮播预览' : '轮播示意预览' }}</figcaption>
    <div class="viewport" :style="{ aspectRatio: auto ? 'auto' : settings.banner_aspect_ratio }">
      <Transition :name="'preview-' + settings.banner_transition">
        <img :key="slides[index]" :src="slides[index]" alt="" :style="{
          position: auto ? 'relative' : 'absolute', height: auto ? 'auto' : '100%',
          objectFit: auto ? 'contain' : settings.banner_image_fit }" />
      </Transition>
      <div v-if="settings.banner_indicators_visible === 'true' && slides.length > 1" class="dots" aria-hidden="true">
        <i v-for="i in dots" :key="i" :class="{ current:index === i }" />
      </div>
    </div>
    <div v-if="slides.length > 1" class="transport">
      <el-button size="small" :disabled="!loop && !index" @click="step(-1)">上一张</el-button>
      <span>{{ index + 1 }} / {{ slides.length }}</span>
      <el-button size="small" :disabled="!loop && index === slides.length - 1" @click="step(1)">下一张</el-button>
      <el-button v-if="settings.banner_autoplay === 'true' && !reduced" size="small" @click="paused = !paused">{{ paused ? '继续预览' : '暂停预览' }}</el-button>
    </div>
  </figure>
</template>

<script setup>
import { computed, ref, onMounted, onUnmounted, watch, watchEffect } from 'vue'

const props = defineProps({ settings:{type:Object,required:true}, images:{type:Array,default:()=>[]}, active:Boolean })
// Two framing charts make cropping, stretching and the original height visible even before the first upload.
function chart(width, height, bg, accent) {
  return 'data:image/svg+xml,' + encodeURIComponent(`<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}"><rect width="100%" height="100%" fill="${bg}"/><rect x="5%" y="8%" width="90%" height="84%" rx="9" fill="none" stroke="${accent}" stroke-width="2" stroke-dasharray="7 5"/><circle cx="63%" cy="36%" r="19%" fill="${accent}"/><path d="M0 ${height} L${width*.32} ${height*.36} L${width*.65} ${height} Z" fill="${accent}" opacity=".64"/></svg>`)
}
const charts = [chart(420,224,'#244a60','#97ded4'), chart(420,150,'#594466','#eac4a1')]
const slides = computed(() => props.images.length ? props.images : charts)
const index = ref(0), paused = ref(false), hidden = ref(document.hidden), reduced = ref(false)
const loop = computed(() => props.settings.banner_loop === 'true')
const auto = computed(() => props.settings.banner_image_fit === 'auto')
const dots = computed(() => {
  const n = Math.min(5, slides.value.length), start = Math.min(Math.max(0, index.value - 2), slides.value.length - n)
  return Array.from({length:n}, (_, i) => start + i)
})
watch(slides, () => { index.value = 0 })
function step(delta) {
  const n = slides.value.length, next = index.value + delta
  index.value = loop.value ? (next + n) % n : Math.min(n - 1, Math.max(0, next))
}
const media = window.matchMedia('(prefers-reduced-motion: reduce)')
function syncMotion() { hidden.value = document.hidden; reduced.value = media.matches }
onMounted(() => { syncMotion(); media.addEventListener('change',syncMotion); document.addEventListener('visibilitychange',syncMotion) })
onUnmounted(() => { media.removeEventListener('change',syncMotion); document.removeEventListener('visibilitychange',syncMotion) })
watchEffect(onCleanup => {
  if (!props.active || paused.value || hidden.value || reduced.value || slides.value.length < 2 || props.settings.banner_autoplay !== 'true') return
  if (!loop.value && index.value === slides.value.length - 1) return
  const timer = setInterval(() => step(1), +props.settings.banner_interval_ms)
  onCleanup(() => clearInterval(timer))
})
</script>

<style scoped>
.preview { min-width:0; margin:0; align-self:start; display:grid; gap:8px }
figcaption,.transport { color:var(--el-text-color-regular); font-size:13px }
.viewport { position:relative; width:100%; overflow:hidden; background:var(--el-fill-color); border-radius:var(--el-border-radius-base); isolation:isolate }
img { display:block; width:100%; inset:0 }
.dots { display:flex; gap:5px; position:absolute; bottom:8px; left:50%; transform:translateX(-50%); padding:4px 6px; border-radius:12px; background:rgb(0 0 0 / .6) }
.dots i { width:5px; height:5px; border-radius:8px; background:white; opacity:.7 }
.dots .current { width:13px; opacity:1 }
.transport { display:flex; align-items:center; gap:6px; flex-wrap:wrap }
.transport .el-button { margin:0 }
.preview-slide-enter-active,.preview-slide-leave-active,.preview-fade-enter-active,.preview-fade-leave-active,.preview-card-enter-active,.preview-card-leave-active { transition:transform .28s ease-out,opacity .28s ease-out }
.viewport img[class*="-leave-active"] { position:absolute!important }
.preview-slide-enter-from { transform:translateX(100%) }
.preview-slide-leave-to { transform:translateX(-100%) }
.preview-fade-enter-from,.preview-fade-leave-to { opacity:0 }
.preview-card-enter-from { transform:translateX(12%) scale(.9); opacity:0 }
.preview-card-leave-to { transform:translateX(-12%) scale(.9); opacity:0 }
@media(prefers-reduced-motion:reduce) { .viewport img { transition:none } }
</style>
