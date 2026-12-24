import { fileURLToPath, URL } from 'node:url';

import { defineConfig } from '@vben/vite-config';

const JAVA_ORIGIN = `http://127.0.0.1:${process.env.JAVA_BACKEND_PORT || '18080'}`;
const FASTAPI_ORIGIN = `http://127.0.0.1:${process.env.MYAGENT_BACKEND_PORT || '18000'}`;

export default defineConfig(async () => {
  return {
    application: {},
    vite: {
      build: {
        rollupOptions: {
          output: {
            manualChunks(id) {
              if (id.includes('node_modules/echarts') || id.includes('node_modules/zrender')) {
                return 'vendor-echarts';
              }
              if (id.includes('node_modules/three')) {
                return 'vendor-three';
              }
              if (id.includes('node_modules/ant-design-vue') || id.includes('node_modules/@ant-design')) {
                return 'vendor-antd';
              }
            },
          },
        },
      },
      resolve: {
        alias: {
          '@shared': fileURLToPath(
            new URL('../../../frontend/packages/shared', import.meta.url),
          ),
          '@fe/scene3d': fileURLToPath(
            new URL('../../../frontend/packages/scene3d', import.meta.url),
          ),
          '@legacy-admin': fileURLToPath(
            new URL('../../../frontend/apps/admin/src', import.meta.url),
          ),
        },
        dedupe: ['vue', 'vue-router', 'pinia', 'ant-design-vue'],
      },
      server: {
        port: Number(process.env.ADMIN_PORT || '4001'),
        strictPort: true,
        fs: {
          allow: [fileURLToPath(new URL('../../..', import.meta.url))],
        },
        proxy: {
          '/api': {
            changeOrigin: true,
            target: JAVA_ORIGIN,
          },
          '/auth': {
            changeOrigin: true,
            target: FASTAPI_ORIGIN,
          },
          '/analysis': {
            changeOrigin: true,
            target: FASTAPI_ORIGIN,
          },
          '/agent-settings': {
            changeOrigin: true,
            target: FASTAPI_ORIGIN,
          },
          '/history': {
            changeOrigin: true,
            target: FASTAPI_ORIGIN,
          },
        },
      },
    },
  };
});
