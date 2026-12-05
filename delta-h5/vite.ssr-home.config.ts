import {defineConfig} from 'vite'
import {inlineStoreIcons} from './scripts/icon-parts.ts'
import vue from '@vitejs/plugin-vue'
import {bundledAvatars} from './scripts/bundled-avatars.ts'
export default defineConfig({
  plugins:[vue(),inlineStoreIcons(),{name:'same-avatar-definitions',config:bundledAvatars().config}],
  // Bundle the production Vue runtime, rather than parsing both CJS implementations on a cold start.
  define:{'process.env.NODE_ENV':JSON.stringify('production')},
  // Shared SFCs outside delta-h5 must resolve this app's Vue and SSR helpers.
  resolve:{dedupe:['vue','@vue/server-renderer']},
  publicDir:false,
  ssr:{noExternal:true},
  build:{minify:true,ssr:'src/ssr/entry-server.ts',outDir:'dist-ssr',rolldownOptions:{output:{entryFileNames:'entry-server.mjs',chunkFileNames:'assets/[name]-[hash].mjs'}}},
})
