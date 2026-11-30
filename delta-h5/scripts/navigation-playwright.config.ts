// Isolated production-bundle checks. Run from delta-h5; default E2E port is never reused.
import { defineConfig, devices } from '@playwright/test'
import { resolve } from 'node:path'
import { realpathSync, statSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { fileURLToPath } from 'node:url'
const root=fileURLToPath(new URL('../',import.meta.url))
const port=Number(process.env.DELTA_NAV_PORT || 18874)
if(!Number.isInteger(port)||port<1024||port>65535||port===18741)throw Error('Use an independent local port')
const baseURL='http://127.0.0.1:'+port
if(!process.env.DELTA_NAV_DIST)throw Error('Set DELTA_NAV_DIST to a separately built production directory')
const dist=realpathSync(resolve(root,process.env.DELTA_NAV_DIST))
if(dist===resolve(root,'dist') || !statSync(resolve(dist,'index.html')).isFile())throw Error('Use a separate --outDir, not dist')
export default defineConfig({
  testDir:resolve(root,'e2e'),testMatch:'**/*.pw.ts',workers:1,timeout:25000,
  outputDir:resolve(process.env.DELTA_NAV_RESULTS || resolve(tmpdir(),'navigation-results-'+port)),
  use:{...devices['iPhone 13'],browserName:'chromium',baseURL,
    launchOptions:{executablePath:process.env.DELTA_CHROMIUM_PATH,args:['--use-fake-device-for-media-stream']}},
  webServer:{cwd:root,command:`npm run preview -- --host 127.0.0.1 --port ${port} --strictPort --outDir "${dist}"`,
    url:baseURL,reuseExistingServer:false,timeout:30000,env:{DELTA_DEV_API:''}},
})
