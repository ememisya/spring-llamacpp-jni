import { createLogger, defineConfig, loadEnv, type ProxyOptions } from 'vite'
import vue from '@vitejs/plugin-vue'
import { resolve } from 'path'

const unavailableCodes = new Set([
  'ECONNREFUSED',
  'ECONNRESET',
  'ETIMEDOUT',
  'EHOSTUNREACH',
  'ENETUNREACH',
  'ENOTFOUND',
  'EAI_AGAIN',
])

export default defineConfig(({ mode }) => {
  const logger = createLogger()
  const handledErrors = new WeakSet<object>()
  const logError = logger.error
  logger.error = (message, options) => {
    if (options?.error && handledErrors.has(options.error)) return
    logError(message, options)
  }

  let backendUnavailable = false
  const backendProxy: ProxyOptions = {
    target:
      loadEnv(mode, __dirname, 'VITE_BACKEND_URL').VITE_BACKEND_URL ||
      'http://127.0.0.1:8081',
    changeOrigin: true,
    configure(proxy) {
      proxy.on('proxyRes', () => {
        backendUnavailable = false
      })
      proxy.on('error', (error, _request, response) => {
        if (
          !unavailableCodes.has((error as NodeJS.ErrnoException).code ?? '') ||
          !response ||
          !('writeHead' in response)
        )
          return

        handledErrors.add(error)
        if (!backendUnavailable) {
          logger.warn(
            'Spring backend unavailable. API requests will return 503 until it reconnects.',
            { timestamp: true },
          )
          backendUnavailable = true
        }
        if (response.writableEnded || response.destroyed) return
        if (response.headersSent) {
          response.destroy()
          return
        }
        response.writeHead(503, {
          'Content-Type': 'application/json',
          'Cache-Control': 'no-store',
        })
        response.end(
          JSON.stringify({ message: 'The Spring backend is unavailable.' }),
        )
      })
    },
  }

  return {
    customLogger: logger,
    // Vite dev/build root
    root: resolve(__dirname, 'src/main/javascript'),

    resolve: {
      alias: {
        '@': resolve(__dirname, 'src/main/javascript'),
      },
    },

    plugins: [vue()],

    server: {
      host: true,
      open: true,
      watch: {
        usePolling: true,
        interval: 100,
      },
      port: 8080,
      strictPort: true,
      cors: true,
      proxy: {
        '/v1': backendProxy,
      },
    },

    build: {
      outDir: resolve(__dirname, 'target/public'),
      emptyOutDir: true,
    },
  }
})
