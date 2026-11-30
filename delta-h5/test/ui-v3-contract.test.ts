import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

const read = (rel: string) => readFileSync(resolve(import.meta.dirname, '..', rel), 'utf8')

describe('KK UI V3 monochrome iOS design system contract', () => {
  it('uses strict monochrome tokens with zero green palette values', () => {
    const tokens = read('src/styles/tokens.css')
    expect(tokens).toContain('--bg: #F5F5F6')
    expect(tokens).toContain('--text: #171719')
    expect(tokens).toContain('--bg: #111113')
    expect(tokens).toContain('--surface: #202022')
    expect(tokens).toContain('--text: #F7F7F8')
    expect(tokens).not.toMatch(/#197348|#7adbaa|#07c160|#10b981|#22c55e|#16a34a/i)
  })

  it('uses unified linear outline symbols for all tabbar icons', () => {
    const sprite = read('src/shared/store-icons.svg')
    for (const id of ['tab-home-active', 'tab-catalog-active', 'tab-players-active', 'tab-messages-active', 'tab-account-active', 'tab-orders-active']) {
      const match = sprite.match(new RegExp(`<symbol id="${id}"[^>]*>`))
      expect(match, `missing ${id}`).toBeTruthy()
      expect(match![0]).toContain('fill="none"')
      expect(match![0]).toContain('stroke="currentColor"')
    }
  })

  it('keeps Mine and Settings grouped lists divider-free', () => {
    const settingsGroup = read('src/features/account/SettingsGroup.vue')
    const playerHome = read('src/features/workforce/PlayerHomeView.vue')
    const wallet = read('src/features/wallet/WalletView.vue')
    expect(settingsGroup).not.toMatch(/border-(block-start|top):/i)
    expect(playerHome).not.toMatch(/border-(block-start|top):/i)
    expect(wallet).not.toMatch(/border-(block-start|top):/i)
  })

  it('syncs theme-color before first paint in entry-shell.js', () => {
    const html = read('index.html')
    const entry = read('public/entry-shell.js')
    expect(html).toContain('name="theme-color"')
    expect(entry).toContain('meta[name="theme-color"]')
  })
})
