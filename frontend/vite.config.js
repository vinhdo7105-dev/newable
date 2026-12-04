import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

const apiTarget = process.env.API_GATEWAY_URL || 'http://localhost:8080'

export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      '/api/catalog': apiTarget,
      '/api/booking': apiTarget,
      '/api/identity': apiTarget,
    },
  },
})
