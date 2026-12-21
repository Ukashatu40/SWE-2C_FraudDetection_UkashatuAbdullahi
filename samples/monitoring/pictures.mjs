// Takes a picture of every dashboard. Called by live.py: node pictures.mjs <grafana url> <folder> <seconds of history> <uid...>
// Fails when a panel reports an error. Needs the packages of samples/event-model and Chrome (CHROME_PATH).
import { createRequire } from "node:module";
import path from "node:path";

const require = createRequire(path.resolve("samples/event-model/package.json"));
const puppeteer = require("puppeteer-core");
const [url, folder, seconds, ...uids] = process.argv.slice(2);
const browser = await puppeteer.launch({
  executablePath: process.env.CHROME_PATH || "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
  args: ["--no-sandbox"],
});
let failed = 0;
for (const uid of uids) {
  const page = await browser.newPage();
  await page.setViewport({ width: 1600, height: 2400 }); // tall, because Grafana draws only panels that are visible
  // Grafana keeps a live connection open, so the network is never idle: wait until no panel is loading any more.
  await page.goto(`${url}/d/${uid}?kiosk&theme=dark&from=now-${seconds}s&to=now&refresh=`, { waitUntil: "load", timeout: 90000 });
  await page.waitForSelector("[data-viz-panel-key]", { timeout: 60000 });
  // Grafana lays out the grid after the panels exist: wait until every panel has a height, nothing is loading,
  // and the layout has stayed the same for two seconds.
  await page.waitForFunction(() => {
    const panels = [...document.querySelectorAll("[data-viz-panel-key]")];
    const layout = panels.map((p) => { const r = p.getBoundingClientRect(); return `${Math.round(r.y)}:${Math.round(r.height)}`; }).join(",");
    const ready = panels.length && panels.every((p) => p.getBoundingClientRect().height > 40) && !document.querySelector('[aria-label="Panel loading bar"], [data-testid*="Panel loading"]');
    const now = Date.now();
    if (!ready || layout !== window.__layout) { window.__layout = layout; window.__since = now; return false; }
    return now - window.__since >= 2000;
  }, { timeout: 90000, polling: 250 });
  const state = await page.evaluate(() => {
    const panels = [...document.querySelectorAll("[data-viz-panel-key]")];
    const bottom = Math.max(...panels.map((p) => p.getBoundingClientRect().bottom));
    const errors = [...document.querySelectorAll('[data-testid*="Panel status error"], [aria-label*="Panel status error"]')].map((e) => e.closest("[data-viz-panel-key]")?.innerText?.slice(0, 80) || "unknown");
    return { panels: panels.length, bottom, errors };
  });
  console.log(`${uid}: ${state.panels} panels, errors: ${JSON.stringify(state.errors)}`);
  if (!state.panels || state.errors.length) failed++;
  // Inside the viewport: a capture beyond it resizes the page, and Grafana lays out the grid again while the picture is taken.
  await page.screenshot({ path: path.join(folder, `${uid}.png`), captureBeyondViewport: false, clip: { x: 0, y: 0, width: 1600, height: Math.min(2400, Math.ceil(state.bottom) + 16) } });
  await page.close();
}
await browser.close();
process.exit(failed ? 1 : 0);
