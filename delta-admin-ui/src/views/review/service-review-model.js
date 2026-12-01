export const reviewScores = [5, 4, 3, 2, 1]
export const maxReviewImages = 9

export function reviewId(value) {
  const id = String(value ?? '')
  return /^[1-9]\d{0,18}$/.test(id) ? id : null
}

export const isAnonymousReview = value => value === true || value === 1 || value === '1'

export function reviewImages(value) {
  let items = value
  if (typeof value === 'string') {
    if (value.trim().startsWith('[')) {
      try { items = JSON.parse(value) } catch { return [] }
    } else items = value.split(',')
  }
  if (!Array.isArray(items)) return []
  return [...new Set(items.filter(item => typeof item === 'string').map(url => url.trim()).filter(url =>
    /^\/file\/[A-Za-z0-9_./-]+\.(?:png|jpe?g|gif|webp)$/i.test(url) &&
    !url.includes('..') && !url.includes('//') && !url.includes('/.private/')))]
}

// The server expects a LocalDateTime, not a UTC instant or a locale-formatted string.
export function reviewLocalTime(value) {
  if (!value) return null
  const time = String(value).replace(' ', 'T')
  return /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(time) ? `${time}:00` : time
}

export const newReviewFilters = () => ({ productId: null, playerId: null, rating: null, anonymous: null, keyword: '', startTime: '', endTime: '' })

export function reviewSearchParams(filters, pageNum, pageSize = 10) {
  return {
    pageNum, pageSize,
    productId: reviewId(filters.productId) ?? undefined,
    playerId: reviewId(filters.playerId) ?? undefined,
    rating: filters.rating ?? undefined,
    anonymous: filters.anonymous ?? undefined,
    keyword: filters.keyword.trim() || undefined,
    startTime: reviewLocalTime(filters.startTime) ?? undefined,
    endTime: reviewLocalTime(filters.endTime) ?? undefined
  }
}

export function reviewDraft(row = {}) {
  return {
    productId: reviewId(row.productId), playerId: reviewId(row.playerId), userId: reviewId(row.userId),
    displayNickname: row.displayNickname ?? '', rating: row.rating ?? null, content: row.content ?? '',
    images: reviewImages(row.images), anonymous: isAnonymousReview(row.anonymous), createdAt: reviewLocalTime(row.createdAt) ?? ''
  }
}

export function reviewPayload(form, original) {
  const images = JSON.stringify(form.images)
  // A historical row may contain paths the current upload policy no longer accepts.
  // Keep their exact server representation unless the operator edits the image list.
  const keepMedia = typeof original?.images === 'string' && images === JSON.stringify(reviewImages(original.images))
  return {
    productId: form.productId, playerId: form.playerId, userId: form.userId,
    displayNickname: form.displayNickname.trim() || null,
    rating: form.rating, content: form.content.trim(), images: keepMedia ? original.images : images,
    anonymous: form.anonymous, createdAt: reviewLocalTime(form.createdAt)
  }
}
