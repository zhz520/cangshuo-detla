// The persisted config row ID is the write authority. Never invent one for a default.
export const bannerFields = [
  { key:'banner_image_fit', label:'图片适应方式', choices:[['cover','铺满裁切'],['contain','完整显示'],['fill','拉伸填充'],['auto','原图高度']] },
  { key:'banner_aspect_ratio', label:'容器宽高比', choices:['2.35/1','16/9','2/1','3/1','4/3'].map(v => [v, v.replace('/', ':')]) },
  { key:'banner_transition', label:'切换方式', choices:[['slide','横向滑动'],['fade','淡入淡出'],['card','卡片切换']] },
  { key:'banner_autoplay', label:'自动播放', toggle:true },
  { key:'banner_interval_ms', label:'播放间隔（秒）' },
  { key:'banner_loop', label:'循环播放', toggle:true },
  { key:'banner_indicators_visible', label:'显示指示点', toggle:true },
]
export const bannerKeys = new Set(bannerFields.map(field => field.key))

export function bannerValue(field, raw) {
  const value = String(raw ?? '')
  if (field.choices) return field.choices.some(([v]) => v === value) ? value : field.choices[0][0]
  if (field.toggle) return value === 'false' ? 'false' : 'true'
  return /^[1-9]\d{3,4}$/.test(value) && +value >= 2000 && +value <= 15000 ? String(+value) : '4500'
}

export function intervalFromSeconds(seconds) {
  const ms = Math.round(seconds * 1000)
  return Number.isFinite(seconds) && seconds >= 2 && seconds <= 15 ? String(ms) : null
}

export const purchaseFeedLabel = '首页真实购买弹幕'
export const purchaseFeedHelp = '开启后，首页以弹幕展示谁购买了什么商品，只显示已同意公开的脱敏昵称和商品名称。关闭后停止展示，不影响订单和支付处理。'
