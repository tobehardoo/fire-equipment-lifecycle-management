import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";

export default defineConfig({
  base: "/display/",
  plugins: [vue()],
  server: {
    port: Number(process.env.DISPLAY_PORT || "4200"),
    strictPort: true,
    proxy: { "/api": { target: `http://127.0.0.1:${process.env.JAVA_BACKEND_PORT || "18080"}`, changeOrigin: true } },
  },
});
