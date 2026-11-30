import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import path from 'node:path'
import { elementOnDemand } from './build-tools/element-on-demand.mjs'
import { precompress } from './build-tools/precompress.mjs'

export default defineConfig({
  plugins: [elementOnDemand(), vue(), precompress()],
  build: {
    target: 'es2018',
    cssTarget: ['chrome79', 'safari13']
  },
  resolve: {
    alias: { '@': path.resolve(__dirname, 'src') }
  },
  server: {
    port: 3000,
    proxy: {
      '/api': {
        target: 'http://localhost:8080/',
        changeOrigin: true,
        rewrite: (path) => path.replace(/^\/api/, '')
      }
    }
  }
})
