import type { Membership } from './accountSummary'

function amount(value:unknown) {
  if ((typeof value !== 'number' && typeof value !== 'string') || (typeof value === 'string' && !value.trim())) return undefined
  const number = Number(value)
  return Number.isFinite(number) ? number : undefined
}

export function membershipTone(rank: number | undefined): number {
  return typeof rank === 'number' && Number.isInteger(rank) && rank > 0 ? Math.min(rank,6) : 1
}

/** Display backend tiers and their spending interval; never infer eligibility or a discount. */
export function membershipPresentation(member:Membership) {
  const tier = member.enabled && member.tier?.name ? member.tier : undefined
  if (!tier) return
  const tone = membershipTone(tier.rank)
  const rate = amount(tier.discountRate)
  const discount = rate != null && rate > 0 && rate <= 1
    ? (rate === 1 ? '无折扣' : (rate * 10).toFixed(2).replace(/\.?0+$/,'') + ' 折') : undefined
  const nextTier = member.nextTier?.name ? member.nextTier : undefined
  const start = amount(tier.minSpend), target = amount(member.nextThreshold ?? nextTier?.minSpend), spend = amount(member.netSpend)
  if (!nextTier || start == null || target == null || spend == null || start < 0 || target <= start) {
    return { tier, tone, discount, nextTier }
  }
  return {
    tier, tone, discount, nextTier,
    progress:Math.min(100,Math.max(0,(spend-start)/(target-start)*100)),
    remaining:Math.max(0,target-spend).toFixed(2),
  }
}
