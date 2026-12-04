import type { CustomerMembershipBadge } from '../components/membership/customerMembership'

type IdentityFlag = boolean | 0 | 1 | '0' | '1' | null

export type PublicUserIdentity = {
  userId?: number | string | null
  anonymous?: IdentityFlag
  isGuest?: IdentityFlag
  customerMembership?: CustomerMembershipBadge | null
}

export function isHiddenIdentity(flag?: IdentityFlag) {
  return flag != null && flag !== false && flag !== 0 && flag !== '0'
}

// 匿名或游客记录不生成主页入口，即使响应中还有用户编号。
export function publicUserHome(identity: PublicUserIdentity) {
  const { userId, anonymous, isGuest } = identity
  if (isHiddenIdentity(anonymous) || isHiddenIdentity(isGuest)) return undefined
  if (typeof userId !== 'string' && (typeof userId !== 'number' || !Number.isSafeInteger(userId))) return undefined
  const id = String(userId)
  if (!/^[1-9][0-9]{0,18}$/.test(id)) return undefined
  return { name: 'public-user-home', params: { id } } as const
}
