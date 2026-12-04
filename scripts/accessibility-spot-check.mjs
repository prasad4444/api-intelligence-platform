import { createRequire } from "node:module";
import fs from "node:fs";

const require = createRequire(new URL("../frontend/package.json", import.meta.url));
const { chromium } = require("@playwright/test");
const baseURL = process.env.UI_BASE_URL || "http://127.0.0.1:8080";
const password = process.env.ADMIN_PASSWORD || process.env.PLATFORM_ADMIN_PASSWORD || "e2e-admin-password";
const output = process.argv[2] || "docs/redesign/accessibility-spot-check.json";

function channel(value) {
  const v = value / 255;
  return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
}
function luminance(rgb) {
  const match = rgb.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)/);
  if (!match) return 1;
  const [, r, g, b] = match.map(Number);
  return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b);
}
function contrast(foreground, background) {
  const a = luminance(foreground), b = luminance(background);
  return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
}

const browser = await chromium.launch({ headless: true, channel: process.env.PLAYWRIGHT_CHANNEL || "msedge" });
const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
await page.goto(baseURL, { waitUntil: "networkidle" });
await page.getByLabel("Username").fill("admin");
await page.getByLabel("Password", { exact: true }).fill(password);
await page.getByRole("button", { name: "Sign in" }).click();
await page.getByRole("heading", { name: "Dashboard", exact: true }).waitFor({ timeout: 20000 });
await page.waitForSelector(".stat-value", { timeout: 20000 });

async function collectContrast() {
  return page.evaluate(() => {
    const styles = selector => {
      const node = document.querySelector(selector);
      if (!node) return null;
      const style = getComputedStyle(node);
      let background = style.backgroundColor;
      if (/rgba\(0,\s*0,\s*0,\s*0\)/.test(background)) background = getComputedStyle(document.body).backgroundColor;
      return { color: style.color, background };
    };
    return {
      body: styles("body"),
      sidebar: styles(".sidebar"),
      activeNavigation: styles(".nav-item.active"),
      primaryButton: styles("button.primary"),
      secondaryControl: styles(".search-button"),
      panel: styles(".panel"),
      mutedText: styles(".muted"),
      sidebarBackground: styles(".sidebar"),
    };
  });
}
function scoreContrast(samples) {
  const pairs = [
    ["bodyText", samples.body],
    ["sidebarText", samples.sidebar],
    ["activeNavigation", samples.activeNavigation],
    ["primaryButton", samples.primaryButton],
    ["secondaryControl", samples.secondaryControl],
    ["mutedText", samples.mutedText],
  ];
  return Object.fromEntries(pairs.filter(([, sample]) => sample).map(([name, sample]) => {
    let background = sample.background;
    if (name === "activeNavigation" && samples.sidebarBackground) background = samples.sidebarBackground.background;
    return [name, Number(contrast(sample.color, background).toFixed(2))];
  }));
}

const lightSamples = await collectContrast();
await page.keyboard.press("Tab");
await page.waitForTimeout(180);
const skipLink = await page.evaluate(() => {
  const active = document.activeElement;
  const box = active?.getBoundingClientRect();
  return { focused: active?.classList.contains("skip-link") || false, visible: !!box && box.width > 0 && box.height > 0 && box.top >= 0 };
});
await page.keyboard.press("Escape");
await page.keyboard.press("Control+k");
const commandPalette = await page.getByRole("dialog", { name: "Command palette" }).isVisible();
await page.keyboard.press("Escape");
await page.getByLabel("Theme", { exact: true }).selectOption("dark");
await page.waitForTimeout(150);
const darkSamples = await collectContrast();
await page.getByLabel("Theme", { exact: true }).selectOption("light");
await page.setViewportSize({ width: 390, height: 844 });
await page.waitForTimeout(200);
const mobile = await page.evaluate(() => ({
  viewportWidth: window.innerWidth,
  documentWidth: document.documentElement.scrollWidth,
  horizontalOverflow: document.documentElement.scrollWidth > window.innerWidth + 1,
}));
const naming = await page.evaluate(() => {
  const visible = node => {
    const box = node.getBoundingClientRect();
    const style = getComputedStyle(node);
    return box.width > 0 && box.height > 0 && style.visibility !== "hidden" && style.display !== "none";
  };
  const buttons = [...document.querySelectorAll("button")].filter(visible);
  const inputs = [...document.querySelectorAll("input,select,textarea")].filter(visible);
  return {
    visibleButtons: buttons.length,
    buttonsWithoutAccessibleName: buttons.filter(node => !(node.textContent || "").trim() && !node.getAttribute("aria-label") && !node.getAttribute("title")).length,
    visibleInputs: inputs.length,
    inputsWithoutAccessibleName: inputs.filter(node => !node.getAttribute("aria-label") && !node.getAttribute("aria-labelledby") && !node.id).length,
  };
});
const report = {
  url: baseURL,
  date: new Date().toISOString(),
  contrast: { light: scoreContrast(lightSamples), dark: scoreContrast(darkSamples), minimumExpected: 4.5 },
  keyboard: { skipLink, commandPalette },
  mobile,
  naming,
  limitations: [
    "Automated spot-check only; it is not a complete WCAG audit.",
    "Canvas/SVG internals, every modal, dense table traversal and screen-reader output require separate validation.",
  ],
};
fs.mkdirSync(output.substring(0, output.lastIndexOf("/")), { recursive: true });
fs.writeFileSync(output, JSON.stringify(report, null, 2));
await browser.close();
console.log(JSON.stringify(report, null, 2));
