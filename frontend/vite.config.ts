import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// In development the Vite server forwards API and WebSocket calls to the
// Spring Boot app on port 8080, so the browser only talks to one origin.
const backend = process.env.FINFLOW_API_URL ?? 'http://localhost:8080'

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': { target: backend, changeOrigin: true },
      '/ws': { target: backend, ws: true, changeOrigin: true },
    },
  },
})
