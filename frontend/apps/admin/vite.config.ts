import { fileURLToPath, URL } from "node:url";
import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";

// 两个后端：Java 提供业务 CRUD，FastAPI 提供鉴权与对话。
// 端口与 java-backend/src/main/resources/application.yml、src/api 的默认值保持一致。
const JAVA_ORIGIN = `http://127.0.0.1:${process.env.JAVA_BACKEND_PORT || "18080"}`;
const FASTAPI_ORIGIN = `http://127.0.0.1:${process.env.MYAGENT_BACKEND_PORT || "18000"}`;

export default defineConfig({
  // 线上以路径前缀区分两个应用（ADR 0007：只有 IP、只发布 80）。
  base: "/admin/",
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
          if (id.includes("node_modules/three/examples") || id.includes("node_modules\\three\\examples")) {
            return "vendor-three-addons";
          }
          if (id.includes("node_modules/three") || id.includes("node_modules\\three")) {
            return "vendor-three";
          }
          if (
            id.includes("node_modules/ant-design-vue") ||
            id.includes("node_modules\\ant-design-vue") ||
            id.includes("node_modules/@ant-design") ||
            id.includes("node_modules\\@ant-design")
          ) {
            return "vendor-antd";
          }
          if (
            id.includes("node_modules/vue") ||
            id.includes("node_modules\\vue") ||
            id.includes("node_modules/pinia") ||
            id.includes("node_modules\\pinia")
          ) {
            return "vendor-vue";
          }
          return undefined;
        },
      },
    },
  },
  server: {
    port: Number(process.env.ADMIN_PORT || "4001"),
    strictPort: true,
    proxy: {
      "/api": { target: JAVA_ORIGIN, changeOrigin: true },
      "/auth": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/analysis": { target: FASTAPI_ORIGIN, changeOrigin: true },
      "/agent-settings": { target: FASTAPI_ORIGIN, changeOrigin: true },
    },
  },
});
