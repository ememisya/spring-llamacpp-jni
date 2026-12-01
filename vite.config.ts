import { defineConfig, loadEnv } from "vite";
import vue from "@vitejs/plugin-vue";
import { resolve } from "path";

export default defineConfig(({ mode }) => ({
  // Vite dev/build root
  root: resolve(__dirname, "src/main/javascript"),

  resolve: {
    alias: {
      "@": resolve(__dirname, "src/main/javascript")
    }
  },

  plugins: [vue()],

  css: {
    preprocessorOptions: {
      scss: {
        additionalData: `@use "@/styles/variables.scss"; @use '@/styles/variables.scss' as *;`,
      }
    }
  },

  server: {
    host: true,
    open: true,
    watch: {
      usePolling: true,
      interval: 100
    },
    port: 8080,
    strictPort: true,
    cors: true,
    proxy: {
      "/v1": loadEnv(mode, __dirname, "VITE_BACKEND_URL").VITE_BACKEND_URL
        || "http://127.0.0.1:8081"
    }
  },

  build: {
    outDir: resolve(__dirname, "target/public"),
    emptyOutDir: true
  }
}));
