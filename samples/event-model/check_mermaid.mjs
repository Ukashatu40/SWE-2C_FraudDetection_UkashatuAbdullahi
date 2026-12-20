// Validate every ```mermaid block in the given markdown files or directories. Usage: node check_mermaid.mjs <path>...
import { JSDOM } from "jsdom";
import fs from "node:fs";
import path from "node:path";
const dom = new JSDOM("<!DOCTYPE html><html><body></body></html>", {
  pretendToBeVisual: true,
});
for (const k of ["window", "document"])
  Object.defineProperty(globalThis, k, {
    value: dom.window[k === "window" ? "self" : k],
    configurable: true,
    writable: true,
  });
for (const k of [
  "Element",
  "HTMLElement",
  "SVGElement",
  "Node",
  "DOMParser",
  "MutationObserver",
  "Option", // Mermaid tests the colour of a box with it
]) {
  try {
    globalThis[k] = dom.window[k];
  } catch {}
}
Object.defineProperty(globalThis, "navigator", {
  value: dom.window.navigator,
  configurable: true,
});
const mermaid = (await import("mermaid")).default;
mermaid.initialize({ startOnLoad: false });
const files = [];
const walk = (p) => {
  const s = fs.statSync(p);
  if (s.isDirectory()) fs.readdirSync(p).forEach((f) => walk(path.join(p, f)));
  else if (p.endsWith(".md")) files.push(p);
};
process.argv.slice(2).forEach(walk);
let blocks = 0,
  bad = 0;
for (const f of files) {
  const text = fs.readFileSync(f, "utf8");
  const re = /```mermaid\n([\s\S]*?)```/g;
  let m,
    i = 0;
  while ((m = re.exec(text))) {
    i++;
    blocks++;
    try {
      await mermaid.parse(m[1]);
    } catch (e) {
      bad++;
      console.log(
        `FAIL ${f} block ${i}: ${String(e.message || e)
          .split("\n")
          .slice(0, 3)
          .join(" | ")}`,
      );
    }
  }
}
console.log(`mermaid blocks checked: ${blocks}; failed: ${bad}`);
process.exit(bad ? 1 : 0);
