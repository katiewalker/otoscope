import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// In development the backend runs on :8080; Vite forwards API, sign-in and webhook calls to it.
export default defineConfig({
  plugins: [react()],
  server: {
    proxy: { '/api': 'http://localhost:8080', '/auth': 'http://localhost:8080' },
  },
})
