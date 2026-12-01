import { expect } from '@playwright/test'
import { test } from './apiFixture'

const portrait = '/file/detail-media-portrait.svg'
const landscape = '/file/detail-media-landscape.svg'
const svg = (width: number, height: number) =>
  '<svg xmlns="http://www.w3.org/2000/svg" width="' + width + '" height="' + height + '"><rect width="100%" height="100%" fill="royalblue"/></svg>'
const mode = (value: string) => JSON.stringify({ mode: value })
const cases = [
  { config: undefined, expected: 'cover', fit: 'cover', sizing: 'wide' },
  { config: mode('contain'), expected: 'contain', fit: 'contain', sizing: 'wide' },
  { config: mode('fill'), expected: 'fill', fit: 'fill', sizing: 'wide' },
  { config: mode('original'), expected: 'original', fit: 'contain', sizing: 'original' },
  { config: JSON.stringify({ mode: 'custom', ratio: '3:4', maxHeight: 168, fit: 'contain', align: 'bottom', radius: 12 }), expected: 'custom', fit: 'contain', sizing: 168 },
  { config: JSON.stringify({ mode: 'custom', height: 152, fit: 'scale-down', align: 'left', radius: 0 }), expected: 'custom', fit: 'scale-down', sizing: 152 },
] as const

for (const [ti, theme] of ['default', 'dark', 'neumorphism'].entries()) {
  for (const [wi, width] of [320, 390, 440].entries()) {
    test('详情图展示、尺寸和原图预览 · ' + theme + ' · ' + width, async ({ page }) => {
      await page.setViewportSize({ width, height: 844 })
      await page.route('**/file/detail-media-*.svg', route => route.fulfill({
        contentType: 'image/svg+xml', body: route.request().url().endsWith(portrait) ? svg(200, 300) : svg(320, 180)
      }))
      const selections = [cases[(ti + wi) % 3]!, cases[3 + ((ti + wi) % 3)]!]
      await page.route('**/api/**', async route => {
        const url = new URL(route.request().url())
        if (url.searchParams.has('view') && url.pathname.endsWith('/config/site')) return route.fallback()
        expect(route.request().method()).toBe('GET')
        const detail = /^\/api\/app\/product\/(1|2)$/.exec(url.pathname)
        const selection = selections[Number(detail?.[1]) - 1]
        let data: unknown = {}
        if (selection) {
          const override = detail?.[1] === '2'
          data = {
            // The other product has a conflicting live default. This page uses the site's config response when no default is bundled.
            detailMediaDefault: override ? mode('fill') : undefined,
            product: { id: Number(detail![1]), name: '商品详情图测试', coverImage: portrait, images: [landscape], detailMedia: override ? selection.config : null }
          }
        } else if (url.pathname.endsWith('/config/theme')) data = { id: theme, userSwitchEnabled: 'false' }
        else if (url.pathname.endsWith('/config/site')) data = { order_purchase_enabled: 'true', product_detail_media: selections[0]?.config }
        else if (url.pathname.endsWith('/skus')) data = { required: false, items: [] }
        else if (url.pathname.includes('/review/')) data = { records: [], pages: 1 }
        await route.fulfill({ json: { code: 200, data } })
      })
      for (const [index, selection] of selections.entries()) {
        await page.goto('/products/' + (index + 1))
        await expect(page.getByRole('heading', { name: '商品详情图测试' })).toBeVisible()
        await expect(page.locator('html')).toHaveAttribute('data-theme', theme)
        const rail = page.locator('.photo-rail')
        const cover = rail.locator('.hero-slide.is-current .product-cover')
        const image = cover.locator('img')
        await expect(rail).toHaveAttribute('data-media-mode', selection.expected)
        await expect(cover).toHaveAttribute('data-media-state', 'ready')
        await expect(image).toHaveCSS('object-fit', selection.fit)
        const size = await rail.evaluate(node => {
          const r = node.getBoundingClientRect()
          return { width: r.width, height: r.height }
        })
        const expected = selection.sizing === 'wide' ? size.width * 9 / 16 :
          selection.sizing === 'original' ? size.width * 1.5 : selection.sizing
        expect(Math.abs(size.height - expected)).toBeLessThan(1.5)
        expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width + 1)
        if (selection.sizing === 168) {
          await expect(image).toHaveCSS('object-position', '50% 100%')
          await expect(cover).toHaveCSS('border-bottom-right-radius', '12px')
        } else if (selection.sizing === 152) {
          await expect(image).toHaveCSS('object-position', '0% 50%')
          await expect(cover).toHaveCSS('border-bottom-right-radius', '0px')
        }
        const trigger = page.getByRole('button', { name: '预览商品主图' })
        await trigger.click()
        const dialog = page.getByRole('dialog')
        await expect(dialog.getByRole('img')).toHaveAttribute('src', portrait)
        await page.keyboard.press('ArrowRight')
        await expect(dialog.getByRole('img')).toHaveAttribute('src', landscape)
        await page.keyboard.press('Escape')
        await expect(trigger).toBeFocused()
      }
    })
  }
}
