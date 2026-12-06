import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// The dev server proxies the admin API, so the browser sees one origin and the gateway needs no CORS setup.
const gateway = process.env.GATEWAY_URL ?? 'http://localhost:8080'

export default defineConfig({
  plugins: [react()],
  server: { port: 5173, proxy: { '/admin': gateway } },
})
