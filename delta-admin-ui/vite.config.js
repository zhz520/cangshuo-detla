import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import path from 'node:path'
import { elementOnDemand } from './build-tools/element-on-demand.mjs'
import { precompress } from './build-tools/precompress.mjs'

export default defineConfig({
  plugins: [elementOnDemand(), vue(), precompress(), {
    name: 'admin-entry-after-recovery-listener',
    apply: 'build',
    transformIndexHtml: { order: 'post', handler(html) {
      // Vite places the entry in <head>. Keep the shell paintable, and install
      // its error listener before a cached 404 can fire on the module element.
      const entries = html.match(/<script type="module"[^>]* src="[^"]+"[^>]*><\/script>/g) || []
      if (entries.length !== 1 || !html.includes('<script src="/admin-boot.js"></script>'))
        throw new Error('Unexpected admin entry layout')
      return html.replace(entries[0], '').replace('</body>', () => entries[0] + '\n  </body>')
    } }
  }],
  build: {
    target: 'es2018',
    cssTarget: ['chrome79', 'safari13']
  },
  resolve: {
    dedupe: ['vue'],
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
