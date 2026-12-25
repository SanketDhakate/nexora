/// <reference types="vitest" />
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: (() => {
      const target = process.env.INFRALIO_API_URL ?? 'http://localhost:8080';
      // Anchored so console pages such as /api-management and /databases are not proxied to the backend.
      return {
        '^/api([/?]|$)': { target, changeOrigin: true },
        '^/public([/?]|$)': { target, changeOrigin: true },
        '^/data([/?]|$)': { target, changeOrigin: true },
        '^/mcp([/?]|$)': { target, changeOrigin: true },
        '/swagger-ui': { target, changeOrigin: true },
        '/v3/api-docs': { target, changeOrigin: true },
        '^/ws([/?]|$)': { target, changeOrigin: true, ws: true },
      };
    })(),
  },
  test: { environment: 'jsdom', setupFiles: ['./src/test/setup.ts'], globals: true },
});
