// Tab-local purchase intentions only. Never cache prices, checkout forms or credentials.
import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { positiveId } from '../../integrations/http'
import { safeImage } from '../../shared/media'

export interface CartLine {
  product: string
  sku: string
  player: string
  title: string
  spec: string
  qty?: number
  cover?: string
  addons?: string[]
  addonNames?: string[]
}

const valid = (v: unknown) => typeof v === 'string' && /^[1-9]\d{0,18}$/.test(v)
const normalizeAddons = (list: unknown): string[] => {
  if (!Array.isArray(list)) return []
  const seen = new Set<string>()
  for (const item of list) {
    if (valid(item)) seen.add(item)
    if (seen.size >= 20) break
  }
  return [...seen].sort()
}
const normalizeAddonNames = (list: unknown): string[] => {
  if (!Array.isArray(list)) return []
  return list
    .filter((v): v is string => typeof v === 'string' && v.trim().length > 0)
    .map(v => v.trim().slice(0, 40))
    .slice(0, 20)
}

export const cartKey = (line: Pick<CartLine, 'product' | 'sku' | 'player' | 'addons'>) => {
  const addons = normalizeAddons(line.addons)
  return addons.length
    ? [line.product, line.sku, line.player, addons.join(',')].join(':')
    : [line.product, line.sku, line.player].join(':')
}

const clampQty = (v: unknown) => (typeof v === 'number' && Number.isSafeInteger(v) ? Math.max(1, Math.min(99, v)) : 1)
const safeCover = (v: unknown) => (typeof v === 'string' && v.length <= 300 && !/[?#]/.test(v) ? safeImage(v) : '')

function safe(v: unknown): v is CartLine {
  if (!v || typeof v !== 'object') return false
  const l = v as CartLine
  return valid(l.product) && (l.player === '' || valid(l.player)) && (l.sku === '' || valid(l.sku)) && typeof l.title === 'string' && typeof l.spec === 'string'
}

// Explicit projection at every storage boundary: extra fields (prices, tokens, form data) are not cart data.
function intention(l: CartLine): CartLine {
  const addons = normalizeAddons(l.addons)
  const addonNames = normalizeAddonNames(l.addonNames)
  return {
    product: l.product,
    sku: l.sku,
    player: l.player,
    title: l.title.slice(0, 120),
    spec: l.spec.slice(0, 120),
    qty: clampQty(l.qty),
    cover: safeCover(l.cover),
    ...(addons.length ? { addons, addonNames } : {}),
  }
}

export const useCart = defineStore('purchase-intentions', () => {
  const scope = ref(''), rows = ref<CartLine[]>([])
  const selectedKeys = ref<string[]>([])
  const totalCount = computed(() => rows.value.reduce((sum, row) => sum + clampQty(row.qty), 0))
  const selectedRows = computed(() => {
    const active = new Set(selectedKeys.value)
    return rows.value.filter(row => active.has(cartKey(row)))
  })
  const selectedCount = computed(() => selectedRows.value.reduce((sum, row) => sum + clampQty(row.qty), 0))
  const allSelected = computed(() => rows.value.length > 0 && selectedRows.value.length === rows.value.length)

  function syncSelection() {
    const validKeys = new Set(rows.value.map(cartKey))
    selectedKeys.value = selectedKeys.value.filter(k => validKeys.has(k))
  }

  function activate(owner: string) {
    const next = owner === 'guest' ? 'guest' : owner ? 'u:' + positiveId(owner) : ''
    if (next === scope.value) return
    scope.value = next; rows.value = []; selectedKeys.value = []
    if (!next) return
    try {
      const data: unknown = JSON.parse(sessionStorage.getItem('delta-h5:cart:' + next) || '[]')
      if (Array.isArray(data)) {
        rows.value = data.filter(safe).slice(0, 50).map(intention)
        selectedKeys.value = []
        save()
      }
    } catch { /* Storage is optional. */ }
  }

  function save() {
    if (scope.value) {
      try {
        sessionStorage.setItem('delta-h5:cart:' + scope.value, JSON.stringify(rows.value.filter(safe).map(intention)))
      } catch {}
    }
  }

  function add(l: CartLine) {
    if (!scope.value || !safe(l) || rows.value.length >= 50 || rows.value.some(x => cartKey(x) === cartKey(l))) return false
    const clean = intention(l)
    rows.value.push(clean)
    save()
    return true
  }

  function setQty(key: string, qty: number) {
    const target = rows.value.find(x => cartKey(x) === key)
    if (!target) return
    target.qty = clampQty(qty); save()
  }

  function toggleSelect(key: string) {
    if (selectedKeys.value.includes(key)) {
      selectedKeys.value = selectedKeys.value.filter(k => k !== key)
    } else if (rows.value.some(x => cartKey(x) === key)) {
      selectedKeys.value = [...selectedKeys.value, key]
    }
  }

  function toggleSelectAll() {
    selectedKeys.value = allSelected.value ? [] : rows.value.map(cartKey)
  }

  function remove(key: string) {
    rows.value = rows.value.filter(x => cartKey(x) !== key)
    syncSelection()
    save()
  }

  function removeMany(keys: string[]) {
    const drop = new Set(keys)
    rows.value = rows.value.filter(x => !drop.has(cartKey(x)))
    syncSelection()
    save()
  }

  function removeOnConfirmation(owner: string, key: string, quantity: number) {
    activate(owner)
    const active = scope.value, row = rows.value.find(x => cartKey(x) === key)
    return () => {
      if (active && scope.value === active && row && rows.value.includes(row) && clampQty(row.qty) === quantity) remove(key)
    }
  }

  function clear() { rows.value = []; selectedKeys.value = []; save() }

  return {
    scope,
    rows,
    selectedKeys,
    selectedRows,
    selectedCount,
    allSelected,
    totalCount,
    activate,
    add,
    setQty,
    toggleSelect,
    toggleSelectAll,
    remove,
    removeMany,
    removeOnConfirmation,
    clear,
  }
})
