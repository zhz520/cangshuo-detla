import { afterEach, expect, it, vi } from 'vitest'
import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { safeImage } from '../src/shared/media'

afterEach(() => vi.unstubAllGlobals())
it.each(['beichen', 'xinghe', 'yeyu', 'zero'])('maps both stable URLs for %s to the same versioned WebP', name => {
  vi.stubGlobal('window', { location: { origin: 'https://tenant.example' } })
  const stem = '/static/images/demo-player-' + name
  const bytes = (ext: string) => readFileSync(new URL('../public' + stem + ext, import.meta.url))
  const webp = bytes('.webp')
  expect(webp.toString('ascii', 0, 4)).toBe('RIFF')
  expect(webp.toString('ascii', 8, 12)).toBe('WEBP')
  // Links embedded outside the SPA still receive a JPEG with the correct MIME.
  expect(bytes('.jpg').subarray(0, 3).toString('hex')).toBe('ffd8ff')
  const revision = createHash('sha256').update(webp).digest('hex').slice(0, 16)
  for (const prefix of ['', 'https://tenant.example']) for (const ext of ['.jpg', '.webp'])
    expect(safeImage(prefix + stem + ext)).toBe(stem + '.webp?v=' + revision)
})

it('does not remap signed, remote or customer-owned media', () => {
  vi.stubGlobal('window', { location: { origin: 'https://tenant.example' } })
  const stem = '/static/images/demo-player-xinghe'
  for (const raw of [stem+'.jpg?signature=test', stem+'.webp?v=old', '/uploads/custom.jpg',
    '/file/demo-player-xinghe.jpg', '/file/a/demo-player-xinghe.webp', '/static/images/demo-player-customer.jpg',
    '/assets/demo-player-xinghe.5aa979f48cce6c39.jpg', 'https://assets.example'+stem+'.jpg',
    'https://another-tenant.example'+stem+'.webp']) {
    expect(safeImage(raw)).toBe(raw)
  }
  expect(safeImage('')).toBe('')
})
