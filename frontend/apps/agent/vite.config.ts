import { fileURLToPath, URL } from "node:url";
import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";

const JAVA_ORIGIN = `http://127.0.0.1:${process.env.JAVA_BACKEND_PORT || "18080"}`;
const FASTAPI_ORIGIN = `http://127.0.0.1:${process.env.MYAGENT_BACKEND_PORT || "18000"}`;

/**
 * Agent 应用。
 * B1 阶段只搭空壳，端口先占 4100（旧聊天前端仍由 frontend/ 根目录的 vite 提供，端口 19000）；
 * B6 把 App.vue 的职责迁进来后，本应用接管 / 与 4000（对应旧 vite.config 的默认值）。
 */
export default defineConfig({
  base: "/",
  plugins: [vue()],
  resolve: {
    alias: {
      "@shared": fileURLToPath(new URL("../../packages/shared", import.meta.url)),
    },
  },
  server: {
    port: Number(process.env.AGENT_PORT || "4100"),
    strictPort: true,
    proxy: {
      "/api": { target: JAVA_ORIGIN, changeOrigin: true },
      "/auth": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/chat": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/history": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/async-tasks": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/visualizations": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/analysis": { target: FASTAPI_ORIGIN, changeOrigin: true },
    },
  },
});
