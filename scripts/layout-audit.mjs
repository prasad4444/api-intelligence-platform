import { createRequire } from "node:module";
import fs from "node:fs";
import path from "node:path";

const require = createRequire(new URL("../frontend/package.json", import.meta.url));
const { chromium } = require("@playwright/test");

const outDir = process.argv[2] || "docs/layout-audit";
const baseURL = process.env.UI_BASE_URL || "http://127.0.0.1:8080";
const adminPassword = process.env.ADMIN_PASSWORD || process.env.PLATFORM_ADMIN_PASSWORD || "e2e-admin-password";
const pageNames = [
  "Dashboard", "API Workspace", "Request Studio", "GitHub", "Jira", "Team Capacity",
  "Dev Utilities", "Test Library", "Architecture", "Governance", "Monitoring",
  "AI Copilot", "Knowledge", "Connection Studio", "Integration Hub", "Connection Health",
  "Network Diagnostics", "Admin",
];
const viewports = [
  { name: "desktop-1440", width: 1440, height: 900 },
  { name: "tablet-768", width: 768, height: 900 },
  { name: "mobile-390", width: 390, height: 844 },
];
const shellSelectors = [
  ".sidebar", ".topbar", ".status-bar", ".ai-launcher", ".ai-dock",
  ".notification-popover", ".intelligence-panel", ".modal-backdrop", ".cc-backdrop",
  ".toast-stack", ".command-palette",
];

function intersects(a, b) {
  return a && b && a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top;
}
function area(r) {
  if (!r) return 0;
  return Math.max(0, Math.min(r.right, r.bottom) - Math.max(r.left, r.top));
}

fs.mkdirSync(outDir, { recursive: true });
const browser = await chromium.launch({ headless: true, channel: process.env.PLAYWRIGHT_CHANNEL || "msedge" });
const page = await browser.newPage({ viewport: viewports[0] });
const consoleErrors = [];
page.on("console", message => {
  if (message.type() === "error") consoleErrors.push(message.text());
});
page.on("pageerror", error => consoleErrors.push(String(error)));

await page.goto(baseURL, { waitUntil: "networkidle" });
await page.locator('input[type="password"], .sidebar').first().waitFor({ timeout: 20000 });
if (await page.getByLabel("Username").count()) {
  await page.getByLabel("Username").fill("admin");
  await page.getByLabel("Password", { exact: true }).fill(adminPassword);
  await page.getByRole("button", { name: "Sign in" }).click();
}
await page.locator(".sidebar").waitFor({ timeout: 20000 });
await page.waitForTimeout(700);

const results = [];
for (const viewport of viewports) {
  await page.setViewportSize({ width: viewport.width, height: viewport.height });
  await page.waitForTimeout(220);
  for (const name of pageNames) {
    if (viewport.width <= 900) {
      await page.keyboard.press("Escape");
      await page.waitForTimeout(120);
      await page.getByRole("button", { name: "Toggle navigation" }).click();
      await page.waitForTimeout(220);
    }
    const navButton = page.locator(`nav button[aria-label="${name}"]`).first();
    if (await navButton.count()) {
      await navButton.click({ timeout: 8000 }).catch(() => {});
    }
    await page.waitForTimeout(420);
    const sample = await page.evaluate((selectors) => {
      const visible = (el) => {
        if (!el) return false;
        const cs = getComputedStyle(el);
        const r = el.getBoundingClientRect();
        return cs.display !== "none" && cs.visibility !== "hidden" && Number(cs.opacity) !== 0 && r.width > 0 && r.height > 0;
      };
      const rectFor = (sel) => {
        const el = document.querySelector(sel);
        if (!visible(el)) return null;
        const r = el.getBoundingClientRect();
        const cs = getComputedStyle(el);
        return {
          left: r.left, top: r.top, right: r.right, bottom: r.bottom,
          width: r.width, height: r.height, position: cs.position, zIndex: cs.zIndex,
        };
      };
      const rects = Object.fromEntries(selectors.map(sel => [sel, rectFor(sel)]));
      const pairs = [];
      for (let i = 0; i < selectors.length; i++) {
        for (let j = i + 1; j < selectors.length; j++) {
          const a = rects[selectors[i]];
          const b = rects[selectors[j]];
          if (a && b && a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top) {
            pairs.push([selectors[i], selectors[j]]);
          }
        }
      }
      const overlays = [".sidebar", ".topbar", ".status-bar", ".ai-launcher", ".ai-dock"]
        .map(sel => ({ sel, rect: rects[sel] })).filter(item => item.rect);
      const contentCollisions = [];
      const main = document.querySelector("main");
      if (main) {
        const mr = main.getBoundingClientRect();
        const meaningful = "button,input,select,textarea,a,h1,h2,h3,p,td,th,li,[role='tab'],[role='row']";
        for (const el of Array.from(main.querySelectorAll(meaningful)).slice(0, 900)) {
          if (!visible(el)) continue;
          const r = el.getBoundingClientRect();
          if (r.width < 8 || r.height < 8) continue;
          const er = {
            left: Math.max(r.left, mr.left),
            top: Math.max(r.top, mr.top),
            right: Math.min(r.right, mr.right),
            bottom: Math.min(r.bottom, mr.bottom),
          };
          er.width = er.right - er.left;
          er.height = er.bottom - er.top;
          if (er.width < 8 || er.height < 8) continue;
          for (const overlay of overlays) {
            const o = overlay.rect;
            if (er.left < o.right && er.right > o.left && er.top < o.bottom && er.bottom > o.top) {
              const x = Math.max(er.left, o.left);
              const y = Math.max(er.top, o.top);
              const w = Math.min(er.right, o.right) - x;
              const h = Math.min(er.bottom, o.bottom) - y;
              const cx = Math.max(0, Math.min(innerWidth - 1, (er.left + er.right) / 2));
              const cy = Math.max(0, Math.min(innerHeight - 1, (er.top + er.bottom) / 2));
              const hit = document.elementFromPoint(cx, cy);
              const occluded = hit && hit !== el && !el.contains(hit) && !hit.contains(el);
              if (w > 2 && h > 2 && occluded) {
                contentCollisions.push({
                  overlay: overlay.sel,
                  element: el.tagName.toLowerCase() + (el.className && typeof el.className === "string" ? "." + el.className.trim().split(/\s+/).slice(0, 2).join(".") : ""),
                  text: (el.textContent || "").trim().replace(/\s+/g, " ").slice(0, 70),
                  intersection: { width: Math.round(w), height: Math.round(h) },
                });
              }
            }
          }
          if (contentCollisions.length >= 12) break;
        }
      }
      const controls = Array.from(document.querySelectorAll(".top-actions > *")).map(el => {
        const r = el.getBoundingClientRect();
        const cs = getComputedStyle(el);
        return {
          tag: el.tagName.toLowerCase(),
          label: (el.getAttribute("aria-label") || el.textContent || el.getAttribute("title") || "").trim().replace(/\s+/g, " ").slice(0, 70),
          width: Math.round(r.width), right: Math.round(r.right), display: cs.display,
        };
      }).filter(item => item.display !== "none" && item.width > 0);
      const counts = new Map();
      for (const item of controls) if (item.label) counts.set(item.label, (counts.get(item.label) || 0) + 1);
      const tablists = Array.from(document.querySelectorAll("[role='tablist']")).map((list, index) => {
        const tabs = Array.from(list.querySelectorAll("[role='tab']"));
        const active = tabs.findIndex(tab => tab.getAttribute("aria-selected") === "true");
        return {
          index,
          label: list.getAttribute("aria-label") || "unlabelled",
          count: tabs.length,
          active,
          rovingTabindex: (active >= 0 && tabs.every((tab, tabIndex) => tabIndex === active ? tab.tabIndex === 0 : tab.tabIndex === -1))
            || (active < 0 && tabs.length > 0 && tabs.filter(tab => tab.tabIndex === 0).length === 1 && tabs.every(tab => tab.tabIndex === 0 || tab.tabIndex === -1)),
          overflowX: list.scrollWidth > list.clientWidth + 1,
        };
      });
      return {
        title: document.querySelector("main h1")?.textContent?.trim() || document.title,
        activePage: document.querySelector(".breadcrumb b")?.textContent?.trim() || "",
        viewport: { width: innerWidth, height: innerHeight },
        horizontalOverflow: document.documentElement.scrollWidth > innerWidth + 1,
        scrollWidth: document.documentElement.scrollWidth,
        rects,
        mainRect: rectFor("main"),
        shellOverlaps: pairs,
        contentCollisions,
        controls,
        duplicateControls: Object.fromEntries(Array.from(counts.entries()).filter(([, count]) => count > 1)),
        clippedControls: controls.filter(item => item.right > innerWidth + 1),
        tablists,
      };
    }, shellSelectors);
    results.push({ ...sample, viewport: viewport.name, page: name });
    if ((viewport.name === "desktop-1440" && ["Dashboard", "Request Studio", "Connection Studio"].includes(name)) ||
        (viewport.name !== "desktop-1440" && name === "Dashboard")) {
      await page.screenshot({ path: path.join(outDir, `${viewport.name}-${name.toLowerCase().replaceAll(" ", "-")}.png`), fullPage: false });
    }
  }
}

const interactions = {};
await page.setViewportSize({ width: 390, height: 844 });
await page.waitForTimeout(220);
await page.getByRole("button", { name: "Toggle navigation" }).click();
await page.waitForTimeout(260);
const drawerOpen = await page.evaluate(() => {
  const sidebar = document.querySelector(".sidebar")?.getBoundingClientRect();
  const scrim = document.querySelector(".nav-scrim");
  const scrimRect = scrim?.getBoundingClientRect();
  return {
    sidebarLeft: sidebar?.left,
    sidebarRight: sidebar?.right,
    scrimVisible: !!scrimRect && scrimRect.width > 0 && scrimRect.height > 0,
  };
});
await page.keyboard.press("Escape");
await page.waitForTimeout(260);
const drawerClosed = await page.evaluate(() => {
  const sidebar = document.querySelector(".sidebar")?.getBoundingClientRect();
  return { sidebarRight: sidebar?.right, scrimPresent: !!document.querySelector(".nav-scrim") };
});
interactions.mobileDrawer = {
  opens: drawerOpen.sidebarLeft >= -1 && drawerOpen.sidebarRight > 200 && drawerOpen.scrimVisible,
  escapeCloses: drawerClosed.sidebarRight < 0 && !drawerClosed.scrimPresent,
  open: drawerOpen,
  closed: drawerClosed,
};

await page.setViewportSize({ width: 1440, height: 900 });
await page.waitForTimeout(220);
await page.locator("nav").getByRole("button", { name: "API Workspace", exact: true }).click();
await page.waitForTimeout(500);
const sections = page.getByRole("tablist", { name: "Sections" }).first();
await sections.waitFor({ timeout: 8000 });
const beforeTab = await sections.evaluate(list => Array.from(list.querySelectorAll('[role="tab"]')).findIndex(tab => tab.getAttribute("aria-selected") === "true"));
await sections.locator('[role="tab"]').nth(Math.max(0, beforeTab)).focus();
await page.keyboard.press("ArrowRight");
await page.waitForTimeout(180);
const afterTab = await sections.evaluate(list => {
  const tabs = Array.from(list.querySelectorAll('[role="tab"]'));
  return {
    active: tabs.findIndex(tab => tab.getAttribute("aria-selected") === "true"),
    count: tabs.length,
    focusIsActive: document.activeElement?.getAttribute("aria-selected") === "true",
  };
});
interactions.tabKeyboard = {
  before: beforeTab,
  after: afterTab.active,
  arrowRightAdvances: beforeTab >= 0 && afterTab.count > 0 && afterTab.active === (beforeTab + 1) % afterTab.count,
  focusFollowsSelection: afterTab.focusIsActive,
};

await page.getByRole("button", { name: "AI Assistant" }).click();
await page.waitForTimeout(220);
interactions.assistantDock = await page.evaluate(() => {
  const dock = document.querySelector(".ai-dock-right")?.getBoundingClientRect();
  const main = document.querySelector("main")?.getBoundingClientRect();
  const status = document.querySelector(".status-bar")?.getBoundingClientRect();
  const overlap = (a, b) => !!a && !!b && Math.min(a.right, b.right) - Math.max(a.left, b.left) > 2 && Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) > 2;
  return {
    visible: !!dock && dock.width > 250 && dock.height > 300,
    layoutAware: !!dock && !!main && !overlap(dock, main),
    clearOfStatusBar: !!dock && !!status && !overlap(dock, status),
  };
});
await page.keyboard.press("Escape");
await page.waitForTimeout(160);

const countEntries = (key) => results.reduce((count, sample) => {
  const value = sample[key];
  return count + (Array.isArray(value) ? value.length : Object.keys(value || {}).length);
}, 0);
const summary = {
  samples: results.length,
  consoleErrors: consoleErrors.length,
  shellOverlaps: countEntries("shellOverlaps"),
  contentCollisions: countEntries("contentCollisions"),
  duplicateControls: countEntries("duplicateControls"),
  clippedControls: countEntries("clippedControls"),
  horizontalOverflow: results.filter(sample => sample.horizontalOverflow).length,
  navigationMismatches: results.filter(sample => sample.activePage !== sample.page).length,
  invalidTablists: results.reduce((count, sample) => count + sample.tablists.filter(list => list.active < 0 || !list.rovingTabindex).length, 0),
  mobileDrawerOpens: interactions.mobileDrawer?.opens === true,
  mobileDrawerEscapeCloses: interactions.mobileDrawer?.escapeCloses === true,
  tabArrowRightAdvances: interactions.tabKeyboard?.arrowRightAdvances === true,
  tabFocusFollowsSelection: interactions.tabKeyboard?.focusFollowsSelection === true,
  assistantDockLayoutAware: interactions.assistantDock?.visible === true
    && interactions.assistantDock?.layoutAware === true
    && interactions.assistantDock?.clearOfStatusBar === true,
};
const failedChecks = [
  summary.consoleErrors,
  summary.shellOverlaps,
  summary.contentCollisions,
  summary.duplicateControls,
  summary.clippedControls,
  summary.horizontalOverflow,
  summary.navigationMismatches,
  summary.invalidTablists,
  summary.mobileDrawerOpens ? 0 : 1,
  summary.mobileDrawerEscapeCloses ? 0 : 1,
  summary.tabArrowRightAdvances ? 0 : 1,
  summary.tabFocusFollowsSelection ? 0 : 1,
  summary.assistantDockLayoutAware ? 0 : 1,
].reduce((count, value) => count + value, 0);
const output = { generatedAt: new Date().toISOString(), baseURL, consoleErrors, interactions, summary, results };
fs.writeFileSync(path.join(outDir, "layout-audit.json"), JSON.stringify(output, null, 2));
await browser.close();
console.log(`Wrote ${path.join(outDir, "layout-audit.json")} with ${results.length} page/viewport samples`);
console.log("Audit summary:", JSON.stringify(summary));
if (failedChecks) {
  console.log(`Failed audit checks: ${failedChecks}`);
  process.exitCode = 2;
}
