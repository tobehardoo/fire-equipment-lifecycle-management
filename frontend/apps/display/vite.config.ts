import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";

export default defineConfig({
  base: "/display/",
  plugins: [vue()],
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
          if (id.includes("node_modules/vue") || id.includes("node_modules\\vue")) {
            return "vendor-vue";
          }
          return undefined;
        },
      },
    },
  },
  server: {
    port: Number(process.env.DISPLAY_PORT || "4200"),
    strictPort: true,
    proxy: { "/api": { target: `http://127.0.0.1:${process.env.JAVA_BACKEND_PORT || "18080"}`, changeOrigin: true } },
  },
});
