import { fileURLToPath, URL } from "node:url";
import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";

const JAVA_ORIGIN = `http://127.0.0.1:${process.env.JAVA_BACKEND_PORT || "18080"}`;
const FASTAPI_ORIGIN = `http://127.0.0.1:${process.env.MYAGENT_BACKEND_PORT || "18000"}`;

export default defineConfig({
  base: "/display/",
  plugins: [vue()],
  resolve: {
    alias: {
      "@shared": fileURLToPath(new URL("../../packages/shared", import.meta.url)),
    },
  },
  build: {
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (id.includes("node_modules/vue") || id.includes("node_modules\\vue") || id.includes("node_modules/pinia") || id.includes("node_modules\\pinia")) {
            return "vendor-vue";
          }
          if (id.includes("node_modules/marked") || id.includes("node_modules/dompurify")) {
            return "vendor-markdown";
          }
          return undefined;
        },
      },
    },
  },
  server: {
    port: Number(process.env.DISPLAY_PORT || "4200"),
    strictPort: true,
    proxy: {
      "/api": { target: JAVA_ORIGIN, changeOrigin: true },
      "/auth": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/chat": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/history": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/agent-settings": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/async-tasks": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/visualizations": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/analysis": { target: FASTAPI_ORIGIN, changeOrigin: true },
    },
  },
});
