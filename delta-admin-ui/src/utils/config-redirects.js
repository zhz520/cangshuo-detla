import { canonicalAdminPath, h5Path, isH5Path } from './h5-route.js'

export const legacyConfigTabs = Object.freeze({
  '/system/email-notifications': 'email',
  '/invitations': 'invitation',
})

export function legacyMembershipTarget(to) {
  if (canonicalAdminPath(to.path).replace(/\/$/, '') !== '/system/config' || to.query.tab !== 'membership') return null
  const { tab, ...query } = to.query
  const path = '/marketing/membership'
  return { path: isH5Path(to.path) ? h5Path(path) : path, query, hash: to.hash, replace: true }
}
