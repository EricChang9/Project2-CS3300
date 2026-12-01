import { defineConfig } from '@playwright/test';
import smoke from './playwright.config.js';

if (!/^(127\.0\.0\.1|localhost):[0-9]+$/.test(process.env.FIRESTORE_EMULATOR_HOST ?? '')) {
  throw new Error('The core flow requires a loopback Firestore emulator. Use the command in frontend/e2e/README.md.');
}

const backend = 'http://127.0.0.1:18080';
const frontend = 'http://127.0.0.1:15173';
const maven = process.platform === 'win32' ? '.\\mvnw.cmd' : './mvnw';

export default defineConfig({
  ...smoke,
  testMatch: 'core-flow.e2e.js',
  workers: 1,
  timeout: 90_000,
  outputDir: 'test-results/core',
  reporter: process.env.CI ? [['list'], ['html', { open: 'never', outputFolder: 'playwright-report/core' }]] : 'list',
  use: { ...smoke.use, baseURL: frontend, locale: 'en-US', timezoneId: 'UTC' },
  webServer: [
    {
      command: `${maven} --batch-mode --no-transfer-progress -Dspring-boot.run.main-class=edu.group17.e2e.PlaywrightApplication spring-boot:test-run`,
      cwd: '../../backend',
      url: `${backend}/api/health`,
      reuseExistingServer: false,
      timeout: 240_000,
      stdout: 'pipe',
      stderr: 'pipe',
    },
    {
      command: 'npm run dev -- --mode e2e --port 15173',
      cwd: '..',
      url: `${frontend}/e2e/core-app.html`,
      reuseExistingServer: false,
      timeout: 120_000,
      stdout: 'pipe',
      stderr: 'pipe',
    },
  ],
});
