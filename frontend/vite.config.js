import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

export default defineConfig(({ mode }) => {
  const isolated = mode === 'test' || mode === 'e2e';
  const env = isolated ? {} : loadEnv(mode, process.cwd(), '');
  return {
    envDir: isolated ? false : undefined,
    plugins: [react()],
    server: {
      port: 5173,
      strictPort: true,
      proxy: { '/api': { target: mode === 'e2e' ? 'http://127.0.0.1:18080' : env.API_PROXY_TARGET || 'http://127.0.0.1:8080' } },
    },
    test: {
      environment: 'jsdom',
      setupFiles: './src/test/setup.js',
      include: ['src/**/*.test.{js,jsx}'],
      clearMocks: true,
    },
  };
});
