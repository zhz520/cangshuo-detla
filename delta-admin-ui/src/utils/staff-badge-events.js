// Reads, failed mutations and settings unrelated to a queue do not invalidate counts.
const changes = [
  /^\/admin\/identity\/applications\/[^/]+$/,
  /^\/(admin|cs)\/refunds\/[^/]+(?:\/(?:approve|reject|retry|review(?:\/start)?))?$/,
  /^\/cs\/complaint\/(?:create|[^/]+\/(?:process|resolve))$/,
  /^\/(admin|cs)\/player\/(?:batch|[^/]+)\/(?:approve|reject|audit|status)$/,
  /^\/admin\/player\/\d+$/,
  /^\/(admin|cs)\/withdraw\/[^/]+\/(?:process|approve|reject)$/,
  /^\/cs\/deposit-refunds\/[^/]+\/(?:review|retry)$/,
  /^\/cs\/(?:relay|replace)\/[^/]+\/(?:approve|reject)$/,
  /^\/admin\/grab-risk\/events\/[^/]+\/review$/,
  /^\/common\/chat\/(?:message\/(?:read|send)|session\/[^/]+\/(?:transfer|close))$/,
  /^\/message\/(?:read-all|read\/[^/]+)$/,
  /^\/(admin|cs)\/order\/[^/]+\/(?:refund|assign\/[^/]+)$/
]
export function changesStaffBadges(config) {
  return /^(?:post|put|patch|delete)$/i.test(config?.method) && changes.some(rule => rule.test(config.url))
}
