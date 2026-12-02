export function membershipTone(rank: number | undefined): number {
  return typeof rank === 'number' && Number.isInteger(rank) && rank > 0 ? Math.min(rank,8) : 1
}
