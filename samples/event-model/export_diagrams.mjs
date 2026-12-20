// Export every Mermaid diagram under diagrams/ to SVG and PNG next to its source (brief p.40).
//   node samples/event-model/export_diagrams.mjs           export diagrams whose source changed
//   node samples/event-model/export_diagrams.mjs --check   fail when an export is missing or stale
// diagrams/exports.json records the hash of the source and settings each export was made from.
// Export needs: PUPPETEER_SKIP_DOWNLOAD=true npm ci --prefix samples/event-model, and Chrome (CHROME_PATH).
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";

const ROOT = "diagrams";
const MANIFEST = path.join(ROOT, "exports.json");
const CHROME =
  process.env.CHROME_PATH ||
  "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome";
const PARALLEL = 4;
const SETTINGS = {
  backgroundColor: "white",
  viewport: { width: 1600, height: 1200, deviceScaleFactor: 2 },
  // Natural size: the default shrinks wide diagrams until the text is unreadable.
  // Mermaid 11.17 gives some long dashed edges one dash as long as the edge, so they look solid.
  mermaidConfig: {
    flowchart: { useMaxWidth: false },
    sequence: { useMaxWidth: false },
    state: { useMaxWidth: false },
    themeCSS: ".edge-pattern-dotted { stroke-dasharray: 4 4 !important; }",
  },
};

const jobs = [];
for (const entry of fs.readdirSync(ROOT, { recursive: true })) {
  if (!entry.endsWith(".md")) continue;
  const text = fs.readFileSync(path.join(ROOT, entry), "utf8");
  const blocks = [...text.matchAll(/```mermaid\n([\s\S]*?)```/g)];
  blocks.forEach(([, source], i) => {
    const name = entry.slice(0, -3) + (i ? `-${i + 1}` : "");
    const hash = crypto.createHash("sha256").update(JSON.stringify(SETTINGS) + source).digest("hex");
    jobs.push({ name, source, hash });
  });
}
jobs.sort((a, b) => (a.name < b.name ? -1 : 1));

const done = fs.existsSync(MANIFEST)
  ? JSON.parse(fs.readFileSync(MANIFEST, "utf8"))
  : {};
const file = (job, ext) => path.join(ROOT, `${job.name}.${ext}`);
const stale = jobs.filter(
  (j) =>
    done[j.name] !== j.hash ||
    !fs.existsSync(file(j, "svg")) ||
    !fs.existsSync(file(j, "png")),
);

if (process.argv.includes("--check")) {
  stale.forEach((j) => console.log(`STALE ${ROOT}/${j.name}`));
  console.log(`diagrams: ${jobs.length}; missing or stale exports: ${stale.length}`);
  process.exit(stale.length ? 1 : 0);
}

const { renderMermaid } = await import("@mermaid-js/mermaid-cli");
const puppeteer = (await import("puppeteer")).default;
const browser = await puppeteer.launch({ executablePath: CHROME });
let failed = 0;
const queue = [...stale];
const worker = async () => {
  for (let job = queue.shift(); job; job = queue.shift()) {
    try {
      for (const ext of ["svg", "png"]) {
        const { data } = await renderMermaid(browser, job.source, ext, {
          ...SETTINGS,
        });
        fs.writeFileSync(file(job, ext), data);
      }
      done[job.name] = job.hash;
    } catch (e) {
      failed++;
      console.log(`FAIL ${job.name}: ${String(e.message || e).split("\n")[0]}`);
    }
  }
};
await Promise.all(Array.from({ length: PARALLEL }, worker));
await browser.close();

const manifest = Object.fromEntries(
  jobs.filter((j) => done[j.name]).map((j) => [j.name, done[j.name]]),
);
fs.writeFileSync(MANIFEST, JSON.stringify(manifest, null, 2) + "\n");
console.log(`exported: ${stale.length - failed}; unchanged: ${jobs.length - stale.length}; failed: ${failed}`);
process.exit(failed ? 1 : 0);
