import { fileURLToPath, URL } from "node:url";
import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";

const JAVA_ORIGIN = `http://127.0.0.1:${process.env.JAVA_BACKEND_PORT || "18080"}`;
const FASTAPI_ORIGIN = `http://127.0.0.1:${process.env.MYAGENT_BACKEND_PORT || "18000"}`;
const ADMIN_ORIGIN = `http://127.0.0.1:${process.env.ADMIN_PORT || "4001"}`;
const DISPLAY_ORIGIN = `http://127.0.0.1:${process.env.DISPLAY_PORT || "4200"}`;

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
      // 本地保留与 Nginx 一致的登录链接，并在同一源共享会话 Cookie。
      "/admin/": { target: ADMIN_ORIGIN, changeOrigin: true, ws: true },
      "/display/": { target: DISPLAY_ORIGIN, changeOrigin: true, ws: true },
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
