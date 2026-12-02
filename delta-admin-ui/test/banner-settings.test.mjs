import assert from 'node:assert/strict'
import test from 'node:test'
import { bannerFields, bannerKeys, bannerValue, intervalFromSeconds } from '../src/utils/banner-settings.js'
import { configSection, configTabs } from '../src/utils/config-sections.js'

test('each stored key is editable under display; absent/invalid rows use public fallback values for preview', () => {
  const defaults = ['cover','2.35/1','slide','true','4500','true','true']
  assert.equal(bannerKeys.size, 7)
  for (const [index, field] of bannerFields.entries()) {
    assert.equal(configSection(field.key), 'banner-playback')
    assert.ok(configTabs.find(tab => tab.id === 'display').panels.some(p => p.id === configSection(field.key)))
    for (const raw of [null,'','invalid']) assert.equal(bannerValue(field, raw), defaults[index])
    if (field.toggle) assert.equal(bannerValue(field, 'false'), 'false')
    for (const [value] of field.choices ?? []) assert.equal(bannerValue(field, value), value)
  }
  assert.equal(configSection('banner_unknown'), '')
})

test('seconds input and integer-ms storage preserve valid precision at both range edges', () => {
  const interval = bannerFields.find(field => field.key === 'banner_interval_ms')
  for (const ms of [2000,2001,4500,12345,15000]) {
    assert.equal(intervalFromSeconds(ms / 1000), String(ms))
    assert.equal(bannerValue(interval, String(ms)), String(ms))
  }
  for (const ms of ['1999','15001','2.2','2e3','02000',' 9000']) assert.equal(bannerValue(interval, ms), '4500')
  for (const sec of [null,1.999,15.001,NaN,Infinity]) assert.equal(intervalFromSeconds(sec), null)
})
