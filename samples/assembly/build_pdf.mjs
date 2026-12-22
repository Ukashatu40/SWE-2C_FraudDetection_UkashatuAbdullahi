// Print the consolidated submission PDF from the plan of samples/assembly/assemble.py (Day 15, brief p.37).
//   python samples/assembly/assemble.py && node samples/assembly/build_pdf.mjs
// Every document of configs/assembly/master.yaml is printed in order, after a page for its day, with a label naming the
// day, the topic and the file. Links between printed documents become links inside the PDF; links to files that are
// not printed (YAML, code) show the path in the repository; linked pictures are printed at the end of their document.
// Mermaid diagrams are drawn by Mermaid in Chrome, as on GitHub. Needs the packages of samples/event-model and Chrome.
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";

const require = createRequire(path.resolve("samples/event-model/package.json"));
const { Marked } = require("marked");
const puppeteer = require("puppeteer");

const CHROME = process.env.CHROME_PATH || "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome";
const PLAN = "target/assembly/plan.json";
const MANIFEST = "docs/submission-manifest.json";
const HTML = "target/assembly/master.html";
const MERMAID = path.resolve("samples/event-model/node_modules/mermaid/dist/mermaid.min.js");

const plan = JSON.parse(fs.readFileSync(PLAN, "utf8"));
const sub = plan.submission;
const doc = sub.documents[0];

const esc = (s) => String(s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
const fileUrl = (p) => "file://" + encodeURI(path.resolve(p));
const docId = (p) => "d-" + p.replace(/[^A-Za-z0-9]+/g, "-");
const dayLabel = (d) => (String(d).includes("-") ? `Days ${d}` : `Day ${d}`);

// GitHub's anchor of a heading, the same rule as samples/event-contracts/check_links.py.
function slug(heading) {
  const text = heading.replace(/!?\[([^\]]*)\]\([^)]*\)/g, "$1").replace(/<[^>]+>/g, "").replace(/`/g, "").trim().toLowerCase();
  return text.replace(/[^\p{L}\p{N}_\- ]/gu, "").replace(/ /g, "-");
}

const printed = new Map();
for (const part of plan.parts) for (const f of part.files) printed.set(f.path, docId(f.path));

function render(file, part) {
  const id = docId(file);
  const dir = path.posix.dirname(file);
  const seen = new Map();
  const figures = [];
  const marked = new Marked({ gfm: true });
  marked.use({
    renderer: {
      heading({ tokens, depth, text }) {
        const base = slug(text);
        const n = seen.get(base) ?? 0;
        seen.set(base, n + 1);
        const level = Math.min(depth + 1, 6); // the part is h1
        return `<h${level} id="${id}--${n ? `${base}-${n}` : base}">${this.parser.parseInline(tokens)}</h${level}>\n`;
      },
      code({ text, lang }) {
        return lang === "mermaid" ? `<pre class="mermaid">${esc(text)}</pre>\n` : `<pre><code>${esc(text)}</code></pre>\n`;
      },
      image({ href, text }) {
        if (/^[a-z][a-z0-9+.-]*:/i.test(href)) return `<img src="${esc(href)}" alt="${esc(text)}">`;
        return `<img src="${fileUrl(path.posix.join(dir, decodeURIComponent(href)))}" alt="${esc(text)}">`;
      },
      link({ href, tokens }) {
        const inner = this.parser.parseInline(tokens);
        if (/^[a-z][a-z0-9+.-]*:/i.test(href)) return `<a href="${esc(href)}">${inner}</a>`;
        if (href.startsWith("#")) return `<a href="#${id}--${esc(href.slice(1).toLowerCase())}">${inner}</a>`;
        const [rel, anchor] = decodeURIComponent(href).split("#");
        const target = path.posix.normalize(path.posix.join(dir, rel)).replace(/\/$/, "");
        if (printed.has(target)) return `<a href="#${printed.get(target)}${anchor ? `--${esc(anchor.toLowerCase())}` : ""}">${inner}</a>`;
        if (/\.(png|svg|jpe?g)$/i.test(target) && fs.existsSync(target)) {
          const fig = `${id}--figure-${figures.length + 1}`;
          figures.push(`<figure id="${fig}"><img src="${fileUrl(target)}"><figcaption>${inner} (${esc(target)})</figcaption></figure>`);
          return `<a href="#${fig}">${inner}</a>`;
        }
        // A file or folder of the repository that is not printed: show where it is.
        return inner.includes(target) ? `<span class="repo"><code>${esc(target)}</code></span>`
          : `<span class="repo">${inner} <code>${esc(target)}</code></span>`;
      },
    },
  });
  const html = marked.parse(fs.readFileSync(file, "utf8"));
  const label = `${dayLabel(part.day)} &middot; ${esc(part.title)} &middot; ${esc(file)}`;
  return `<section class="doc" id="${id}"><div class="doc-label">${label}</div>${html}${figures.join("\n")}</section>`;
}

function page() {
  const date = new Date().toISOString().slice(0, 10);
  const count = plan.parts.reduce((n, p) => n + p.files.length, 0);
  const cover = `<section class="cover"><div class="code">${esc(sub.project_code)} &middot; SWE-2C</div>
    <h1>${esc(sub.title)}</h1><div class="subtitle">Master Architecture Document, with every deliverable of Days 1 to 15</div>
    <table><tr><td>Author</td><td>${esc(sub.author)}</td></tr>
    <tr><td>Repository</td><td>SWE-2C_FraudDetection_${esc(sub.file_name_author)}</td></tr>
    <tr><td>Printed</td><td>${date}, from the files listed in configs/assembly/master.yaml</td></tr>
    <tr><td>Contents</td><td>${plan.parts.length} parts, ${count} documents; machine-readable files are listed in the appendix</td></tr>
    <tr><td>With it</td><td>${esc(sub.workbook.output.split("/").pop())} (cost model); ${sub.presentation.files.map((f) => esc(f.split("/").pop())).join(", ")} (Board presentation, notes in ${esc(sub.presentation.notes)})</td></tr>
    <tr><td>Labels</td><td>[PDF] from the brief; TARGET; ESTIMATE; ASSUMED; SIMULATED; MEASURED</td></tr></table></section>`;
  const toc = `<section class="toc"><h1>Contents</h1><ol>${plan.parts.map((p) =>
    `<li><a href="#part-${p.id}">${dayLabel(p.day)}: ${esc(p.title)}</a><ol>${p.files.map((f) =>
      `<li><a href="#${docId(f.path)}">${esc(f.title)}</a></li>`).join("")}</ol></li>`).join("")}
    <li><a href="#part-appendix">Appendix: machine-readable deliverables</a></li></ol></section>`;
  const parts = plan.parts.map((p) => `<section class="part" id="part-${p.id}"><div class="day">${dayLabel(p.day)}</div>
    <h1>${esc(p.title)}</h1><div class="pages">Brief ${esc(p.pages)}</div>
    <ol>${p.files.map((f) => `<li><a href="#${docId(f.path)}">${esc(f.title)}</a></li>`).join("")}</ol></section>
    ${p.files.map((f) => render(f.path, p)).join("\n")}`).join("\n");
  const appendix = `<section class="part" id="part-appendix"><div class="day">Days 4-14</div><h1>Appendix: machine-readable deliverables</h1>
    <div class="pages">Brief p.40. These files are the sources of the documents above; they are in the repository, not printed.</div></section>
    <section class="doc"><table><thead><tr><th>Day</th><th>Deliverable</th><th>Path in the repository</th></tr></thead><tbody>
    ${plan.machine_readable.map((m) => `<tr><td>${esc(m.day)}</td><td>${esc(m.what)}</td><td><code>${esc(m.path)}</code></td></tr>`).join("")}
    </tbody></table></section>`;
  return `<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>${esc(sub.project_code)} ${esc(sub.title)}</title>
    <link rel="stylesheet" href="${fileUrl("samples/assembly/print.css")}"><script src="file://${encodeURI(MERMAID)}"></script></head>
    <body>${cover}${toc}${parts}${appendix}</body></html>`;
}

fs.mkdirSync(path.dirname(HTML), { recursive: true });
fs.writeFileSync(HTML, page());

const browser = await puppeteer.launch({ executablePath: CHROME, args: ["--allow-file-access-from-files"] });
try {
  const tab = await browser.newPage();
  // Lay out at the width of the printed page (A4 less the margins, 182 mm) to find tables that would not fit.
  await tab.setViewport({ width: 688, height: 1000 });
  await tab.emulateMediaType("print");
  await tab.goto(fileUrl(HTML), { waitUntil: "load", timeout: 0 });
  const tight = await tab.evaluate(() => {
    const tables = [...document.querySelectorAll("table")].filter((t) => t.getBoundingClientRect().width > 690);
    tables.forEach((t) => t.classList.add("tight"));
    return tables.length;
  });
  const failed = await tab.evaluate(async () => {
    // Fit the page width; dotted edges as in diagrams/ (samples/event-model/export_diagrams.mjs).
    mermaid.initialize({ startOnLoad: false, securityLevel: "loose", theme: "default",
      flowchart: { useMaxWidth: true }, sequence: { useMaxWidth: true }, state: { useMaxWidth: true },
      themeCSS: ".edge-pattern-dotted { stroke-dasharray: 4 4 !important; }" });
    const errors = [];
    for (const node of document.querySelectorAll("pre.mermaid")) {
      try { await mermaid.run({ nodes: [node] }); }
      catch (e) { errors.push(`${node.closest("section")?.id}: ${String(e).slice(0, 120)}`); node.classList.add("mermaid-error"); }
      // Mermaid draws a syntax error as a picture instead of throwing.
      const svg = node.querySelector("svg");
      if (svg && (svg.getAttribute("aria-roledescription") === "error" || svg.textContent.includes("Syntax error"))) {
        errors.push(`${node.closest("section")?.id}: syntax error`);
      }
    }
    // Nothing may be wider than the page, or Chrome shrinks every page to fit it.
    const over = [...document.querySelectorAll("section > *")].filter((e) => e.getBoundingClientRect().width > 690)
      .map((e) => `${e.closest("section").id}: ${e.tagName} ${Math.round(e.getBoundingClientRect().width)} px`);
    errors.push(...over.map((o) => `wider than the page: ${o}`));
    // A diagram much wider than high is turned a quarter: its width runs along the height of the page (245 mm), and
    // it is scaled down if it would then be wider than the page (182 mm). The text keeps its size (print.css).
    const MM = 96 / 25.4;
    for (const node of document.querySelectorAll("pre.mermaid")) {
      const svg = node.querySelector("svg");
      const box = svg?.viewBox?.baseVal;
      if (!box || box.width / box.height <= 2.2) continue;
      let length = 245, across = (245 * box.height) / box.width;
      if (across > 182) { length *= 182 / across; across = 182; }
      node.classList.add("turned");
      node.style.width = `${across}mm`;
      node.style.height = `${length}mm`;
      Object.assign(svg.style, { width: `${length}mm`, height: `${across}mm`,
        transform: `translateY(${length * MM}px) rotate(-90deg)` });
    }
    return errors;
  });
  const wide = await tab.$$eval("pre.mermaid.turned", (s) => s.length);
  const diagrams = await tab.$$eval("pre.mermaid svg", (s) => s.length);
  const missing = await tab.$$eval("img", (imgs) => imgs.filter((i) => !i.complete || i.naturalWidth === 0).map((i) => i.src));
  if (failed.length || missing.length) {
    console.error([...failed.map((f) => `diagram failed: ${f}`), ...missing.map((m) => `picture missing: ${m}`)].join("\n"));
    process.exitCode = 1;
  }
  const small = "font-size:7px;width:100%;padding:0 14mm;color:#888;display:flex;justify-content:space-between;font-family:Arial";
  await tab.pdf({
    path: doc.output, format: "A4", printBackground: true, outline: true, tagged: true, timeout: 0,
    displayHeaderFooter: true, margin: { top: "18mm", bottom: "16mm", left: "14mm", right: "14mm" },
    headerTemplate: `<div style="${small}"><span>${sub.project_code} &middot; ${sub.title}</span><span>Master Architecture Document</span></div>`,
    footerTemplate: `<div style="${small}"><span>${sub.author}</span><span>Page <span class="pageNumber"></span> of <span class="totalPages"></span></span></div>`,
  });
  const bytes = fs.readFileSync(doc.output);
  const pages = (bytes.toString("latin1").match(/\/Type\s*\/Page[^s]/g) || []).length;
  const manifest = fs.existsSync(MANIFEST) ? JSON.parse(fs.readFileSync(MANIFEST, "utf8")) : {};
  manifest[doc.output] = { sources: plan.sources, pages, bytes: bytes.length, diagrams,
    sha256: crypto.createHash("sha256").update(bytes).digest("hex") };
  fs.writeFileSync(MANIFEST, JSON.stringify(manifest, null, 1) + "\n");
  console.log(`${doc.output}: ${pages} pages, ${(bytes.length / 1e6).toFixed(1)} MB, ${diagrams} diagrams (${wide} turned), ${tight} wide tables, ${failed.length} failed`);
} finally {
  await browser.close();
}
