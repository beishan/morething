import tailwindcss from '@tailwindcss/vite'
import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vite'

export default defineConfig({
  plugins: [vue(), tailwindcss()],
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
