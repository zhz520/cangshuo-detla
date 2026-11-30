import {defineConfig} from 'vite'
import vue from '@vitejs/plugin-vue'
import {bundledAvatars} from './scripts/bundled-avatars.ts'
export default defineConfig({
  plugins:[vue(),{name:'same-avatar-definitions',config:bundledAvatars().config}],
  // Bundle the production Vue runtime, rather than parsing both CJS implementations on a cold start.
  define:{'process.env.NODE_ENV':JSON.stringify('production')},
  publicDir:false,
  ssr:{noExternal:true},
  build:{minify:true,ssr:'src/ssr/entry-server.ts',outDir:'dist-ssr',rolldownOptions:{output:{entryFileNames:'entry-server.mjs',chunkFileNames:'assets/[name]-[hash].mjs'}}},
})
