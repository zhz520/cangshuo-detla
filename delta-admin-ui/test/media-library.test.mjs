import test from 'node:test'
import assert from 'node:assert/strict'
import { buildInventory } from '../../deploy/qa/theme-route-inventory.mjs'
import { buildMobileNavigationSections } from '../src/utils/mobile-navigation.js'
import { activeNavigationMenu, buildNavigation } from '../src/utils/navigation.js'
import { canonicalMediaPath, mediaPreviewUrl } from '../src/utils/media-preview.js'

test('PC and staff H5 expose the media library only to administrators with system access', async () => {
  const path = '/system/media'
  const { routes } = await buildInventory()
  for (const prefix of ['', '/h5']) {
    const route = routes.admin.find(entry => entry.path === prefix + path)
    assert.equal(route?.component, '@/views/system/MediaLibrary.vue')
    assert.deepEqual(route.meta.roles, ['admin'])
    assert.equal(route.meta.permission, 'system.manage')
    assert.equal(route.meta.demoReadOnly, true)
  }
  const { meta } = routes.admin.find(entry => entry.path === path)
  const screens = [{ path: '/system', meta: { roles: ['admin'] }, children: [{ path: 'media', meta }] }]
  const nav = buildNavigation(screens, 'admin', grant => grant === 'system.manage')
  assert.equal(activeNavigationMenu(path, nav), 'nav-content')
  assert.equal(buildMobileNavigationSections(nav, [], {}).flatMap(group => group.items)[0]?.route, path)
  assert.deepEqual(buildNavigation(screens, 'cs', () => true), [])
  assert.deepEqual(buildNavigation(screens, 'admin', () => false), [])
})

test('image replacement changes only the displayed preview URLs, not the canonical link', () => {
  const url = '/file/tenant-a/2026/12/03/0123456789abcdef0123456789abcdef.jpg'
  assert.equal(mediaPreviewUrl(url, url + '?v=revision%3A2'), url + '?v=revision%3A2')
  assert.equal(mediaPreviewUrl(url, url + '?v=2', 320), url.replace('/file/', '/file/thumbnail/320/') + '?v=2')
  assert.equal(mediaPreviewUrl(url), url)
  assert.equal(mediaPreviewUrl(url, 'https://other.invalid' + url + '?v=2'), url)
  assert.equal(mediaPreviewUrl(url, undefined, undefined, '2026-12-03T20:00:00'), url + '?v=2026-12-03T20%3A00%3A00')
  assert.equal(canonicalMediaPath('https://other.invalid' + url), '')
  assert.equal(canonicalMediaPath(url + '?v=2'), '')
})
