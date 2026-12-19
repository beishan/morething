import { readFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import { compile } from 'tailwindcss'
import daisyui from 'daisyui'
import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vite'

export default defineConfig({
  plugins: [
    vue(),
    {
      name: 'workspace-styles',
      enforce: 'pre',
      async transform(css, id) {
        if (!id.endsWith('/workspace.css')) return
        const resolve = createRequire(import.meta.url).resolve
        const compiler = await compile(css, {
          loadStylesheet: async name => ({
            base: '', path: resolve(name), content: await readFile(resolve(name), 'utf8'),
          }),
          loadModule: async name => {
            if (name !== 'daisyui') throw new Error(`Unsupported CSS plugin: ${name}`)
            return { base: '', module: daisyui }
          },
        })
        // workspace.css declares the utility list with @source inline().
        return compiler.build([])
      },
    },
  ],
  server: {
    proxy: {
      '/api/v1': 'http://localhost:8080',
      '/api/health': {
        target: 'http://localhost:8080',
        rewrite: () => '/actuator/health/readiness',
      },
    },
  },
})
