import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig(({ mode }) => {
  const { SERVER_PORT = '8090' } = loadEnv(mode, '..', 'SERVER_PORT')
  return {
    plugins: [react()],
    server: {
      host: '127.0.0.1',
      strictPort: true,
      proxy: { '/api': `http://127.0.0.1:${SERVER_PORT}` },
    },
  }
})
