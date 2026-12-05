import { createRequire } from "node:module";
import fs from "node:fs";
import path from "node:path";

const require = createRequire(new URL("../frontend/package.json", import.meta.url));
const { chromium } = require("@playwright/test");

const outDir = process.argv[2] || "docs/redesign/after";
const baseURL = process.env.UI_BASE_URL || "http://127.0.0.1:8080";
const adminPassword = process.env.ADMIN_PASSWORD || process.env.PLATFORM_ADMIN_PASSWORD;
if (!adminPassword || adminPassword.includes("${")) {
  throw new Error("Set ADMIN_PASSWORD or PLATFORM_ADMIN_PASSWORD for visual capture.");
}

const pages = [
  "Dashboard",
  "API Workspace",
  "Request Studio",
  "Test Library",
  "GitHub",
  "Jira",
  "Team Capacity",
  "Governance",
  "Architecture",
  "AI Copilot",
  "Dev Utilities",
  "Integration Hub",
  "Connection Studio",
  "Monitoring",
  "Admin",
];

fs.mkdirSync(outDir, { recursive: true });
const browser = await chromium.launch({ headless: true, channel: process.env.PLAYWRIGHT_CHANNEL || "msedge" });
const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
page.on("console", message => {
  if (message.type() === "error") console.error("browser-console-error:", message.text());
});
await page.goto(baseURL, { waitUntil: "networkidle" });
await page.getByLabel("Username").fill("admin");
await page.getByLabel("Password", { exact: true }).fill(adminPassword);
await page.getByRole("button", { name: "Sign in" }).click();
await page.getByRole("heading", { name: "Dashboard", exact: true }).waitFor({ timeout: 20000 });
await page.waitForSelector(".stat-value", { timeout: 20000 });

for (const name of pages) {
  await page.locator("nav").getByRole("button", { name, exact: true }).click();
  await page.getByRole("heading", { name, exact: true }).waitFor({ timeout: 15000 });
  if (name === "Architecture") await page.locator(".diagram svg").waitFor({ timeout: 15000 }).catch(() => {});
  await page.waitForTimeout(350);
  await page.screenshot({
    path: path.join(outDir, name.toLowerCase().replaceAll(" ", "-") + ".png"),
    fullPage: true,
  });
}

await page.locator("nav").getByRole("button", { name: "Dashboard", exact: true }).click();
await page.getByLabel("Theme", { exact: true }).selectOption("dark");
await page.waitForTimeout(250);
await page.screenshot({ path: path.join(outDir, "dashboard-dark.png"), fullPage: true });
await page.setViewportSize({ width: 390, height: 844 });
await page.getByLabel("Theme", { exact: true }).selectOption("light");
await page.waitForTimeout(250);
await page.screenshot({ path: path.join(outDir, "dashboard-mobile.png"), fullPage: true });
await browser.close();
console.log(`Captured ${pages.length + 2} screenshots in ${outDir}`);
