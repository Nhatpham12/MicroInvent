import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    // Gọi backend thật khi chạy dev (VITE_API_MODE=api): /api, /ws → api-gateway :8080, cùng origin nên không vướng CORS
    proxy: {
      '/api': 'http://localhost:8080',
      '/ws': { target: 'ws://localhost:8080', ws: true },
    },
  },
})
