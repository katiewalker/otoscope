import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'

// `npm run dev` serves the app from Vite, so it forwards API and sign-in calls to the backend on :8080.
// The built app needs no proxy: in production the backend serves it alongside the API.
export default defineConfig({
  plugins: [react()],
  test: { environment: 'jsdom', setupFiles: ['./src/testSetup.ts'] },
  server: {
    proxy: { '/api': 'http://localhost:8080', '/auth': 'http://localhost:8080' },
  },
})
