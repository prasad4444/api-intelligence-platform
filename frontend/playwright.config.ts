import { defineConfig } from "@playwright/test";
export default defineConfig({
  testDir: "./e2e",
  workers: 1,
  timeout: 45000,
  use: {
    baseURL: "http://127.0.0.1:8080",
    viewport: { width: 1440, height: 1000 },
    channel: process.env.PLAYWRIGHT_CHANNEL || undefined,
    trace: "retain-on-failure",
  },
  reporter: [["list"], ["html", { open: "never" }]],
  webServer: {
    command:
      'java -jar ../target/api-intelligence-platform-1.0.0-SNAPSHOT.jar --spring.datasource.url="jdbc:sqlite::memory:" --platform.admin-password=e2e-admin-password --platform.vault-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=',
    url: "http://127.0.0.1:8080",
    timeout: 60000,
    reuseExistingServer: !process.env.CI,
    env: {
      ADMIN_PASSWORD: "e2e-admin-password",
      VAULT_KEY: "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    },
  },
});
