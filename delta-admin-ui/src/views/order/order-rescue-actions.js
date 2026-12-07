const DISPATCH = new Set(['PAID', 'ASSIGNED'])
const REFUND = new Set(['PAID', 'ASSIGNED', 'ACCEPTED', 'WAITING_TEAMMATE', 'IN_PROGRESS',
  'COMPLETED', 'CONFIRMED', 'REVIEWED', 'DISPUTED', 'ARBITRATED'])

export function orderRescueActions(row, { admin, staffId, manage, refund }) {
  // A missing projection is not evidence that no hold or financial record exists.
  if (!row || typeof row.staffActionBlocks !== 'string'
    || (!admin && row.csId != null && String(row.csId) !== String(staffId))) return {}
  const blocks = new Set(row.staffActionBlocks.split(','))
  const claim = blocks.has('CLAIM')
  const booked = blocks.has('BOOKED')
  const team = manage && !claim && !booked
  const primary = team && !blocks.has('LEVEL')
  const early = !row.acceptTime && !row.startTime && !row.completeTime && !row.confirmTime
  const dispatch = primary && early && DISPATCH.has(row.status) && (row.status === 'ASSIGNED' || !row.playerId)
  const validPayment = !blocks.has('REFUND_PAYMENT')
  const unpaid = team && early && !row.playerId && !blocks.has('UNPAID_WRITE')
  return {
    team,
    primary,
    assign: dispatch && (!admin || validPayment),
    release: dispatch && Boolean(row.playerId || row.designatedPlayerId),
    confirm: manage && !claim && Number(row.settled || 0) !== 1 && Boolean(row.playerId) && row.status === 'COMPLETED',
    refund: refund && !claim && validPayment && REFUND.has(row.status),
    batchAssign: admin && dispatch && validPayment && !row.designatedPlayerId,
    assignCs: admin && ((dispatch && validPayment) || (unpaid && row.status === 'PENDING_PAYMENT')),
    cancel: admin && unpaid && row.status === 'PENDING_PAYMENT',
    remove: admin && unpaid && ['PENDING_PAYMENT', 'CANCELLED'].includes(row.status)
  }
}
