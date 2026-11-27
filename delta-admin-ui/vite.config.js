import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import path from 'path'

export default defineConfig({
  plugins: [vue()],
  build: {
    target: 'es2018',
    cssTarget: ['chrome79', 'safari13'],
    rollupOptions: {
      output: {
        manualChunks(id) {
          const normalized = id.replace(/\\/g, '/')
          if (!normalized.includes('node_modules')) return
          if (normalized.includes('/@element-plus/icons-vue/')) return 'element-plus-icons'
          if (normalized.includes('/element-plus/')) {
            if (/\/element-plus\/es\/(?:(index|component|defaults|make-installer|plugin)|components\/index)\.mjs$/.test(normalized)) {
              return 'element-plus-entry'
            }
            if (/\/element-plus\/es\/components\/(table|table-v2)\//.test(normalized)) {
              return 'element-plus-table'
            }
            if (/\/element-plus\/es\/components\/(date-picker|date-picker-panel|time-picker|time-select|calendar)\//.test(normalized)) {
              return 'element-plus-datetime'
            }
            if (/\/element-plus\/es\/components\/(select|select-v2|tree|tree-v2|tree-select|cascader|cascader-panel|transfer|mention|autocomplete|pagination)\//.test(normalized)) {
              return 'element-plus-select'
            }
            return 'element-plus-core'
          }
          if (normalized.includes('/@element-plus/')) return 'element-plus-core'
          if (normalized.includes('/vue/') || normalized.includes('/@vue/') || normalized.includes('/pinia/') || normalized.includes('/vue-router/')) return 'vue-vendor'
          return 'vendor'
        }
      }
    }
  },
  resolve: {
    alias: {
      '@': path.resolve(__dirname, 'src')
    }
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
