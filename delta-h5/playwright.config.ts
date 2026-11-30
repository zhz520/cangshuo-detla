import { defineConfig, devices } from '@playwright/test'
import { readFileSync,existsSync } from 'node:fs'
import { createHash } from 'node:crypto'

const host = 'http://127.0.0.1:18741'
const entry = process.env.DELTA_E2E_DIST === '1' ? 'preview' : 'dev'
export default defineConfig({
  metadata: {
    uiSource: process.env.DELTA_UI_FINGERPRINT ?? '',
    uiBundle: entry==='preview' && existsSync('dist/index.html')
      ? createHash('sha256').update(readFileSync('dist/index.html')).digest('hex') : '',
  },
  testDir: './e2e',
  testMatch: '**/*.pw.ts',
  timeout: 25000,
  workers: 2,
  use: {
    baseURL: host,
    screenshot: process.env.DELTA_AUDIT_CAPTURE==='1' ? 'on' : 'off', // isolated local E2E only
    ...devices['iPhone 13'],
    browserName: 'chromium',
    launchOptions: { executablePath: process.env.DELTA_CHROMIUM_PATH, args:['--use-fake-device-for-media-stream'] },
  },
  webServer: { command: `npm run ${entry} -- --port 18741 --strictPort`, url: host, reuseExistingServer: false, timeout: 30000, env: { DELTA_DEV_API: '' } },
})
