import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    // FE gọi BFF cùng origin (/api) nên cookie phiên hoạt động và không cần CORS. BFF mặc định chạy ở cổng 3000.
    // xfwd: gửi IP thật của trình duyệt cho BFF (X-Forwarded-For) để gateway giới hạn tốc độ đúng người.
    proxy: {
      '/api': { target: process.env.BFF_URL ?? 'http://localhost:3000', changeOrigin: false, xfwd: true },
      // WebSocket thông báo realtime (STOMP) vẫn đi thẳng gateway.
      '/ws': { target: 'ws://localhost:8080', ws: true },
    },
  },
})
