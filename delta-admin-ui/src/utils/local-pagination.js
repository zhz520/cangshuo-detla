import { computed, ref, watch } from 'vue'

/**
 * Lightweight client-side pagination for admin array tables.
 * Automatically clamps the current page when filters or mutations shrink total rows.
 */
export function useLocalPagination(source, defaultLimit = 10) {
  const page = ref(1)
  const limit = ref(defaultLimit)
  const list = computed(() => {
    const raw = typeof source === 'function' ? source() : source?.value
    return Array.isArray(raw) ? raw : []
  })
  const total = computed(() => list.value.length)
  const totalPages = computed(() => Math.max(1, Math.ceil(total.value / Math.max(1, limit.value))))

  watch([total, limit], () => {
    if (page.value > totalPages.value) page.value = totalPages.value
    if (page.value < 1) page.value = 1
  })

  const pagedRows = computed(() => {
    const size = Math.max(1, Number(limit.value) || defaultLimit)
    const start = (Math.max(1, Number(page.value) || 1) - 1) * size
    return list.value.slice(start, start + size)
  })

  return { page, limit, total, totalPages, pagedRows }
}
