import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig(({ mode }) => {
  const { SERVER_PORT = '8090' } = loadEnv(mode, '..', 'SERVER_PORT')
  const origin = (loadEnv(mode, '.').VITE_API_BASE_URL || '').replace(/\/+$/, '')
  if (origin) {
    const url = new URL(origin)
    const local = ['localhost', '127.0.0.1'].includes(url.hostname)
    if (
      url.origin !== origin ||
      origin.includes('*') ||
      !(url.protocol === 'https:' || (local && url.protocol === 'http:'))
    ) {
      throw new Error('VITE_API_BASE_URL에는 API 서버의 HTTPS 출처만 입력하세요.')
    }
  }
  return {
    plugins: [
      react(),
      {
        name: 'hotel-content-security',
        apply: 'build',
        transformIndexHtml() {
          return [
            {
              tag: 'meta',
              injectTo: 'head-prepend',
              attrs: {
                'http-equiv': 'Content-Security-Policy',
                content:
                  "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; object-src 'none'; base-uri 'self'; connect-src 'self' " +
                  origin,
              },
            },
          ]
        },
      },
    ],
    server: {
      host: '127.0.0.1',
      strictPort: true,
      proxy: { '/api': { target: `http://127.0.0.1:${SERVER_PORT}`, changeOrigin: false } },
    },
  }
})
