import { defineConfig } from '@playwright/test';

const mavenWrapper = process.platform === 'win32' ? '.\\mvnw.cmd' : './mvnw';
export const maven = process.env.PLAYWRIGHT_USE_SYSTEM_MAVEN === 'true' ? 'mvn' : mavenWrapper;

export default defineConfig({
  testDir: '.',
  testMatch: '*.spec.js',
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: {
    baseURL: 'http://127.0.0.1:5173',
    browserName: 'chromium',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  webServer: [
    {
      command: `${maven} --batch-mode --no-transfer-progress spring-boot:run`,
      cwd: '../../backend',
      url: 'http://127.0.0.1:8080/api/health',
      env: { FIRESTORE_ENABLED: 'false' },
      reuseExistingServer: !process.env.CI,
      timeout: 240_000,
    },
    {
      command: 'npm run dev',
      cwd: '..',
      url: 'http://127.0.0.1:5173',
      env: { API_PROXY_TARGET: 'http://127.0.0.1:8080' },
      reuseExistingServer: !process.env.CI,
      timeout: 120_000,
    },
  ],
});
