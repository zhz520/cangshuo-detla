/** Player-facing order and chat responses intentionally omit price rules and buyer identity. */
export type CustomerMembershipBadge = {
  name: string
  rank: number
  iconKey?: string | null
  iconUrl?: string | null
  iconSize?: number | null
}
