import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    // HTML meta보다 먼저 주입되는 개발 스크립트에도 OAuth 콜백 쿼리를 전달하지 않는다.
    headers: { 'Referrer-Policy': 'origin' },
    // AI 연결과 생성 접수는 브라우저의 Origin과 Host가 같아야 한다.
    proxy: { '/api': { target: 'http://127.0.0.1:8080', changeOrigin: false } },
  },
})
