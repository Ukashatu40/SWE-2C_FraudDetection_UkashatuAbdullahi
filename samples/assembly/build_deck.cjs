// Board presentation, 15 minutes (Day 15, brief p.36): executive summary, architecture overview, detection strategy,
// resilience and security, operational readiness, risk mitigation; backup slides for the questions of p.19.
//   npm ci --prefix samples/assembly && node samples/assembly/build_deck.cjs [--pdf | --check]
// Writes presentation/463549C_UkashatuAbdullahi_BoardPresentation.pptx and presentation/speaker-notes.md; with --pdf
// also the PDF, printed by LibreOffice in a container (docker build -t swe2c/impress:local samples/assembly/libreoffice).
// Fails when the speaker notes of the timed slides need more than 15 minutes at 130 words a minute. --check writes
// nothing: it fails when the notes file differs from the deck or a file is missing.
// Every figure is taken from the documents named in the notes, with the label it has there.
const fs = require("node:fs");
const path = require("node:path");
const { execFileSync } = require("node:child_process");
const pptxgen = require("pptxgenjs");

const OUT = "presentation/463549C_UkashatuAbdullahi_BoardPresentation";
const WORDS_PER_MINUTE = 130;
const LIMIT_MINUTES = 15;

// Colours: navy ink for structure, amber for the one thing to look at; the four score bands keep their meaning.
const C = {
  ink: "14213D", ink2: "2B3C5C", text: "1B2430", muted: "5B6676", mist: "EEF2F7", line: "D3DAE5", white: "FFFFFF",
  pale: "C9D3E3", accent: "D9961A", approve: "2E7D4F", stepup: "C98A12", review: "C8641F", decline: "B03A2E",
};
const FONT = "Calibri";

const pres = new pptxgen();
pres.layout = "LAYOUT_16x9"; // 10 x 5.625 in
pres.author = "Ukashatu Abdullahi";
pres.company = "Zetheta assessment 463549C";
pres.title = "Real-Time Fraud Detection Microservices Architecture: Board presentation";
pres.theme = { headFontFace: FONT, bodyFontFace: FONT };

pres.defineSlideMaster({
  title: "DARK",
  background: { color: C.ink },
  objects: [
    { placeholder: { options: { name: "title", type: "title", x: 0.6, y: 1.25, w: 8.8, h: 1.5, fontFace: FONT, fontSize: 38, bold: true, color: C.white, valign: "bottom", align: "left", margin: 0 }, text: "" } },
    { placeholder: { options: { name: "body", type: "body", x: 0.6, y: 2.9, w: 8.8, h: 1.0, fontFace: FONT, fontSize: 16, color: C.pale, valign: "top", margin: 0 }, text: "" } },
    { text: { text: "Zetheta 463549C · SWE-2C", options: { x: 0.6, y: 5.1, w: 5, h: 0.3, fontFace: FONT, fontSize: 10, color: C.pale } } },
  ],
});
pres.defineSlideMaster({
  title: "CONTENT",
  background: { color: C.white },
  margin: [0.5, 0.5, 0.6, 0.5],
  objects: [
    { placeholder: { options: { name: "title", type: "title", x: 0.5, y: 0.28, w: 9.0, h: 0.72, fontFace: FONT, fontSize: 30, bold: true, color: C.ink, valign: "middle", margin: 0 }, text: "" } },
    { text: { text: "463549C · ShieldPay fraud platform · Board review", options: { x: 0.5, y: 5.2, w: 6, h: 0.3, fontFace: FONT, fontSize: 10, color: C.muted, margin: 0 } } },
  ],
  slideNumber: { x: 9.0, y: 5.2, w: 0.5, h: 0.3, fontFace: FONT, fontSize: 10, color: C.muted, align: "right" },
});

const slides = []; // { title, minutes counted?, notes }

function slide(master, title, notes, { timed = true } = {}) {
  const s = pres.addSlide({ masterName: master, sectionTitle: currentSection });
  s.addText(title, { placeholder: "title" });
  s.addNotes(notes);
  slides.push({ title, notes, timed });
  return s;
}
let currentSection = "";
function section(title) {
  currentSection = title;
  pres.addSection({ title });
}

const text = (s, t, o) => s.addText(t, { isTextBox: true, fontFace: FONT, color: C.text, margin: 0, valign: "top", ...o });
const box = (s, o) => s.addShape(pres.shapes.ROUNDED_RECTANGLE, { rectRadius: 0.08, line: { type: "none" }, ...o });

// A card: tinted rounded box, bold head, body text.
function card(s, { x, y, w, h, head, body, fill = C.mist, headColor = C.ink, bodySize = 14, name }) {
  box(s, { x, y, w, h, fill: { color: fill }, objectName: name });
  if (head) text(s, head, { x: x + 0.18, y: y + 0.14, w: w - 0.36, h: 0.4, fontSize: 16, bold: true, color: headColor });
  if (body) {
    const items = Array.isArray(body) ? body : [body];
    text(s, items.map((t, i) => ({ text: t, options: { bullet: items.length > 1 ? { indent: 12 } : false, breakLine: i < items.length - 1, paraSpaceAfter: 4 } })),
      { x: x + 0.18, y: y + (head ? 0.58 : 0.16), w: w - 0.36, h: h - (head ? 0.72 : 0.3), fontSize: bodySize, color: headColor === C.white ? C.white : C.text });
  }
}

// A big figure with its explanation and label (MEASURED, ESTIMATE, ...).
function stat(s, { x, y, w, value, label, tag, color = C.ink, size = 34 }) {
  text(s, value, { x, y, w, h: 0.62, fontSize: size, bold: true, color, valign: "bottom" });
  text(s, label, { x, y: y + 0.68, w, h: 0.75, fontSize: 13, color: C.text });
  if (tag) text(s, tag, { x, y: y + 1.42, w, h: 0.25, fontSize: 10, bold: true, color: C.muted, charSpacing: 1 });
}

// Numbered circle: the motif of lists in this deck.
function numbered(s, { x, y, w, n, body, dark = false, size = 14 }) {
  s.addShape(pres.shapes.OVAL, { x, y, w: 0.42, h: 0.42, fill: { color: dark ? C.accent : C.ink }, line: { type: "none" } });
  text(s, String(n), { x, y, w: 0.42, h: 0.42, fontSize: 15, bold: true, color: C.white, align: "center", valign: "middle" });
  text(s, body, { x: x + 0.6, y: y - 0.2, w: w - 0.6, h: 0.82, fontSize: size, color: dark ? C.white : C.text, valign: "middle" });
}

function arrow(s, x1, y1, x2, y2) {
  s.addShape(pres.shapes.LINE, { x: Math.min(x1, x2), y: Math.min(y1, y2), w: Math.max(Math.abs(x2 - x1), 0.001), h: Math.max(Math.abs(y2 - y1), 0.001),
    flipV: (y2 < y1) !== (x2 < x1), line: { color: C.muted, width: 1.25, endArrowType: "triangle" } });
}

function node(s, { x, y, w, h = 0.62, label, sub, fill = C.ink, color = C.white }) {
  box(s, { x, y, w, h, fill: { color: fill } });
  text(s, sub ? [{ text: label, options: { bold: true, breakLine: true } }, { text: sub, options: { fontSize: 11 } }] : label,
    { x: x + 0.08, y, w: w - 0.16, h, fontSize: 13, bold: !sub, color, align: "center", valign: "middle" });
}

// The four score bands of p.12, the visual thread of the deck.
function bands(s, { x, y, w, h, labels }) {
  const parts = [[200, C.approve, "0–199 approve"], [400, C.stepup, "200–599 step-up: OTP, biometric"], [200, C.review, "600–799 analyst review"], [201, C.decline, "800–1000 decline"]];
  let left = x;
  for (const [span, color, label] of parts) {
    const width = (w * span) / 1001;
    s.addShape(pres.shapes.RECTANGLE, { x: left, y, w: width - 0.03, h, fill: { color }, line: { type: "none" } });
    if (labels) text(s, label, { x: left + 0.08, y, w: width - 0.16, h, fontSize: 12, bold: true, color: C.white, valign: "middle" });
    left += width;
  }
}

function table(s, rows, { x, y, w, colW, fontSize = 12, rowH }) {
  const head = rows[0].map((t) => ({ text: t, options: { bold: true, color: C.white, fill: { color: C.ink } } }));
  const body = rows.slice(1).map((r, i) => r.map((t) => ({ text: t, options: { fill: { color: i % 2 ? C.white : C.mist } } })));
  s.addTable([head, ...body], { x, y, w, colW, rowH, fontFace: FONT, fontSize, color: C.text, valign: "middle", margin: [3, 5, 3, 5],
    border: { type: "solid", pt: 0.5, color: C.line } });
}

// ---------------------------------------------------------------------------------------------------------------- slides
section("Executive summary");

{
  const s = slide("DARK", "Deciding every payment before it is approved", `About 30 seconds.
Good morning. I was asked to re-architect the ShieldPay fraud platform after the losses of Q3 2025. In the next fifteen minutes I will show you the problem, the architecture, how it detects fraud, how it stays up and secure, what it costs, and the three decisions I need from you today.
Every number I show carries a label: measured, estimated, assumed or simulated. Where something is not built yet, I will say so.`);
  s.addText("Real-time fraud detection platform for ShieldPay\nRisk & Technology Board · 22 December 2026", { placeholder: "body" });
  bands(s, { x: 0.6, y: 4.25, w: 8.8, h: 0.12, labels: false });
  text(s, "Ukashatu Abdullahi, Platform Architect", { x: 0.6, y: 4.55, w: 8.8, h: 0.35, fontSize: 14, color: C.white });
}

{
  const s = slide("CONTENT", "A 15-minute gap lets fraud through", `About 1 minute. Brief p.19.
Today the monolith approves a payment first and scores it in a batch every fifteen minutes. Attackers learned the timing: they fit ten to twenty frauds into one gap, and the alert comes after the money has gone.
The result: losses went from 12 to 53 crore rupees a quarter. At the same time false positives rose from 0.3 to 2.1 percent, so we also decline honest customers.
The fix is not a faster batch. The decision has to happen before the approval, on every payment, as the second row shows.`);
  const figures = [["15 min", "between a payment and its score: the batch interval"], ["12 → 53", "crore INR of fraud losses a quarter, up to Q3 2025"],
    ["0.3 → 2.1%", "false positives: honest customers declined"], ["10–20", "frauds fit into one gap before any alert"]];
  figures.forEach(([value, label], i) => {
    const x = 0.5 + i * 2.3;
    box(s, { x, y: 1.2, w: 2.1, h: 1.75, fill: { color: C.mist } });
    stat(s, { x: x + 0.15, y: 1.2, w: 1.85, value, label, size: 28, color: i === 1 ? C.decline : C.ink });
  });
  text(s, "[PDF p.19]", { x: 0.5, y: 3.0, w: 3, h: 0.25, fontSize: 10, color: C.muted });
  text(s, "Today", { x: 0.5, y: 3.45, w: 1.1, h: 0.55, fontSize: 14, bold: true, color: C.decline, valign: "middle" });
  node(s, { x: 1.6, y: 3.45, w: 2.2, h: 0.55, label: "Payment approved", fill: C.ink2 });
  arrow(s, 3.85, 3.72, 4.6, 3.72);
  text(s, "up to 15 min", { x: 3.8, y: 3.25, w: 0.9, h: 0.25, fontSize: 10, color: C.muted, align: "center" });
  node(s, { x: 4.65, y: 3.45, w: 2.2, h: 0.55, label: "Batch scores it", fill: C.ink2 });
  arrow(s, 6.9, 3.72, 7.25, 3.72);
  node(s, { x: 7.3, y: 3.45, w: 2.2, h: 0.55, label: "Alert: money gone", fill: C.decline });
  text(s, "Proposed", { x: 0.5, y: 4.25, w: 1.1, h: 0.55, fontSize: 14, bold: true, color: C.approve, valign: "middle" });
  node(s, { x: 1.6, y: 4.25, w: 2.2, h: 0.55, label: "Payment arrives", fill: C.ink2 });
  arrow(s, 3.85, 4.52, 4.6, 4.52);
  text(s, "< 100 ms", { x: 3.8, y: 4.05, w: 0.9, h: 0.25, fontSize: 10, color: C.muted, align: "center" });
  node(s, { x: 4.65, y: 4.25, w: 2.2, h: 0.55, label: "Scored and explained", fill: C.ink2 });
  arrow(s, 6.9, 4.52, 7.25, 4.52);
  node(s, { x: 7.3, y: 4.25, w: 2.2, h: 0.55, label: "Approve, step-up, review, decline", fill: C.approve });
}

{
  const s = slide("CONTENT", "Decide every payment before approval", `About 1 minute 15. Master Document section 1.
Three numbers summarise the result.
Fast: the target from the brief is 100 milliseconds at the 99th percentile. On a laptop, through all services, we measured 31.8. That is not production, but it shows the design has room.
Resilient: we replaced services and broke them on purpose under load in a Kubernetes cluster. Of 39,178 calls, none went unanswered.
Affordable: about 122,000 dollars a month for three regions, a sixth of a US cent a payment. With the assumed loss reductions it pays back within three months of the cut-over.
What I ask today: approve the first three phases, eighteen weeks in which the old system keeps deciding, and the Neo4j licence.`);
  const cols = [
    ["Fast", "31.8 ms", "p99 of the whole decision path on a laptop; the target is 100 ms [PDF p.6]", "MEASURED"],
    ["Resilient", "0 of 39,178", "calls unanswered through releases and three injected failures in a cluster", "MEASURED, k3s"],
    ["Affordable", "0.17 ¢", "a payment; 121,806 USD a month for three cells; payback 1.5–2.8 months", "ESTIMATE"],
  ];
  cols.forEach(([head, value, label, tag], i) => {
    const x = 0.5 + i * 3.1;
    box(s, { x, y: 1.15, w: 2.8, h: 2.55, fill: { color: C.mist } });
    text(s, head, { x: x + 0.2, y: 1.28, w: 2.4, h: 0.35, fontSize: 16, bold: true, color: C.muted });
    stat(s, { x: x + 0.2, y: 1.6, w: 2.45, value, label, tag, size: 30 });
  });
  box(s, { x: 0.5, y: 3.95, w: 9.0, h: 1.05, fill: { color: C.ink } });
  text(s, [{ text: "Asked today  ", options: { bold: true, color: C.accent } },
    { text: "approve phases 0–2 (18 weeks; the old system keeps deciding) and the Neo4j Enterprise licence", options: { color: C.white } }],
    { x: 0.75, y: 3.95, w: 8.5, h: 1.05, fontSize: 17, valign: "middle" });
}

section("Architecture overview");

{
  const s = slide("CONTENT", "Twelve services in five security zones", `About 1 minute 15. C4 levels 1 to 3, Days 2 and 3; ADR-002, ADR-018.
The platform has twelve business services, inside the eight to twelve the brief allows, in five zones that are also Kubernetes namespaces with their own network rules.
The most important line is the card data zone: transaction-ingestion is the last service that sees a card number, and only the gateway in front of it passes one through. Everything after it sees a keyed hash. That keeps the PCI DSS scope to those two.
The gateway and its guard on the left are Envoy and a small helper; they are not counted among the twelve.
The decision zone holds the three engines and the feature store. They are separate because they compute differently and must fail independently.
Inside, services talk gRPC; at the edge, REST. Events go through Kafka, keyed by card so one card's events stay in order. Each service owns its database. A check proves there is no cycle in the synchronous calls.`);
  const zones = [
    ["Edge", ["api-gateway", "gateway-guard"], 1.5, "Envoy and its guard: not among the 12"],
    ["Card data", ["transaction-ingestion"], 1.75, "Last stop of card numbers; PCI DSS scope with the gateway"],
    ["Decision", ["risk-scoring", "rule-engine", "anomaly-detection", "graph-analysis", "feature-store"], 1.95, ""],
    ["Business", ["customer-profile", "reference-data", "case-management", "notification", "analytics"], 1.95, ""],
    ["Audit", ["audit-compliance"], 1.55, ""],
  ];
  let x = 0.5;
  for (const [zone, services, w, note] of zones) {
    const card = zone === "Card data";
    box(s, { x, y: 1.15, w, h: 2.75, fill: { color: card ? C.ink : C.mist } });
    text(s, zone, { x: x + 0.12, y: 1.25, w: w - 0.24, h: 0.38, fontSize: 16, bold: true, color: card ? C.accent : C.ink });
    text(s, services.map((n, i) => ({ text: n, options: { breakLine: i < services.length - 1, paraSpaceAfter: 5 } })),
      { x: x + 0.12, y: 1.7, w: w - 0.24, h: 1.6, fontSize: 12, color: card ? C.white : C.text });
    if (note) text(s, note, { x: x + 0.12, y: 3.15, w: w - 0.24, h: 0.65, fontSize: 11, color: card ? C.pale : C.muted });
    x += w + 0.075;
  }
  const facts = [["gRPC inside, REST outside", "one contract per operation"], ["13 Kafka topics", "keyed by card; outbox per writer"], ["A database per service", "no synchronous cycle (checked)"]];
  facts.forEach(([head, body], i) => card(s, { x: 0.5 + i * 3.1, y: 4.08, w: 2.8, h: 0.95, head, body, bodySize: 12 }));
}

{
  const s = slide("CONTENT", "Three engines in parallel, 100 ms", `About 1 minute. Latency budget, Day 3; ADR-004; fallbacks, Day 8.
This is one payment. The gateway passes it to ingestion, which stores it and asks risk-scoring for a decision within 66 milliseconds.
Risk-scoring asks the three engines at the same time, each with its own deadline: rules 30, the model 25, the graph 35. Rules and model read their features from the feature store within 10.
The brief draws these steps one after the other. In sequence they would not fit 100 milliseconds; in parallel they do.
The key property: a missing engine never blocks a payment. It makes the decision stricter. The approval limit drops from 200 to 20, so more payments are stepped up, and an alert fires.`);
  node(s, { x: 0.5, y: 2.35, w: 1.25, label: "Gateway", sub: "REST, TLS" });
  arrow(s, 1.8, 2.66, 2.1, 2.66);
  node(s, { x: 2.15, y: 2.35, w: 1.75, label: "transaction-ingestion", sub: "stores, then asks" });
  arrow(s, 3.95, 2.66, 4.3, 2.66);
  text(s, "66 ms", { x: 3.85, y: 2.3, w: 0.55, h: 0.25, fontSize: 10, color: C.muted, align: "center" });
  node(s, { x: 4.35, y: 2.35, w: 1.45, label: "risk-scoring", sub: "combines, explains", fill: C.accent });
  const engines = [["rule-engine", "30 ms"], ["anomaly-detection", "25 ms"], ["graph-analysis", "35 ms"]];
  engines.forEach(([label, ms], i) => {
    const y = 1.25 + i * 1.1;
    node(s, { x: 6.2, y, w: 1.75, label, sub: `deadline ${ms}`, fill: C.ink2 });
    arrow(s, 5.85, 2.66, 6.15, y + 0.31);
  });
  node(s, { x: 8.3, y: 1.8, w: 1.2, h: 0.62, label: "feature-store", sub: "10 ms", fill: C.mist, color: C.ink });
  arrow(s, 8.0, 1.56, 8.25, 1.95);
  arrow(s, 8.0, 2.66, 8.25, 2.3);
  box(s, { x: 0.5, y: 4.3, w: 9.0, h: 0.75, fill: { color: C.mist } });
  text(s, [{ text: "A missing engine never blocks a payment: ", options: { bold: true } }, { text: "the decision gets stricter (approval limit 200 → 20) and an alert fires." }],
    { x: 0.7, y: 4.3, w: 8.6, h: 0.75, fontSize: 15, valign: "middle" });
  text(s, "Deadlines from configs/grpc/service-policies.yaml (TARGET)", { x: 0.5, y: 3.75, w: 5, h: 0.3, fontSize: 10, color: C.muted });
}

section("Detection strategy");

{
  const s = slide("CONTENT", "Three kinds of evidence, one score", `About 1 minute 15. Days 7 to 9; ADR-010, ADR-011, ADR-013, ADR-014, ADR-015, ADR-016.
Rules catch what we know: twenty rules held as data, not code. Velocity is counted inside the decision, so a burst of frauds is counted before any batch or even Kafka sees it. A new rule needs three people and seven days in shadow.
The model catches what we do not know yet: a supervised model plus an isolation forest that needs no labels. It runs inside the Java service, so there is no network hop, and every score comes with SHAP values.
The graph catches organised fraud: rings of cards sharing devices and addresses. Two-step lookups happen during the decision; community detection runs offline.
Risk-scoring combines all three, by default with a Bayesian method, into one score from 0 to 1000 and maps it to the four bands of the brief. Every decision carries an explanation a regulator can read.`);
  const cols = [
    ["Rules: the known", ["20 rules as versioned data", "Velocity counted in the decision", "Three people, 7 days in shadow"]],
    ["Model: the unknown", ["Supervised plus isolation forest", "Inside the service: no hop", "SHAP values for every score"]],
    ["Graph: the organised", ["Rings of cards, devices, mules", "Two-step lookups in the decision", "Communities computed offline"]],
  ];
  cols.forEach(([head, body], i) => card(s, { x: 0.5 + i * 3.1, y: 1.15, w: 2.8, h: 2.4, head, body, bodySize: 15 }));
  bands(s, { x: 0.5, y: 3.85, w: 9.0, h: 0.55, labels: true });
  text(s, "One score from 0 to 1000, bands per market, channel and card product [PDF p.12]; Bayesian aggregation (ADR-015)", { x: 0.5, y: 4.55, w: 9, h: 0.3, fontSize: 11, color: C.muted });
}

{
  const s = slide("CONTENT", "92% of fraud caught at 0.5% false alarms", `About 1 minute. Model report, Day 8. All of this is simulated on synthetic data.
The chart shows recall: the share of fraud caught when we allow half a percent of honest payments to be flagged. The champion model finds 92 percent. The isolation forest alone, without any labels, still finds 44 percent: that is our protection against patterns nobody has seen.
I want to be clear: these are synthetic data. Real detection and false positive rates are unknown until the shadow phase, where the new system runs next to the old one for eight weeks without deciding.
One more problem the brief itself contains: fraud labels arrive 30 to 90 days late, so a detection-rate alert would page a month too late. Instead a probe replays known attacks every five minutes and pages within eleven.`);
  s.addChart(pres.charts.BAR, [{ name: "Recall at 0.5% of honest payments flagged", labels: ["Logistic regression (baseline)", "Isolation forest, no labels", "Model 2026.12.1", "Champion 2026.12.2"], values: [85.1, 43.8, 87.5, 92.3] }], {
    x: 0.5, y: 1.15, w: 5.4, h: 3.75, barDir: "bar", chartColors: [C.ink2, C.ink2, C.ink2, C.accent],
    showValue: true, dataLabelPosition: "outEnd", dataLabelFormatCode: '0.0"%"', dataLabelFontSize: 12, dataLabelFontFace: FONT, dataLabelColor: C.text,
    valAxisMaxVal: 100, valAxisMinVal: 0, valAxisHidden: true, valGridLine: { style: "none" }, catGridLine: { style: "none" },
    catAxisLabelFontSize: 12, catAxisLabelFontFace: FONT, catAxisLabelColor: C.text, showLegend: false,
    showTitle: true, title: "Recall with 0.5% of honest payments flagged (SIMULATED)", titleFontSize: 12, titleFontFace: FONT, titleColor: C.muted,
  });
  const points = [["No labels needed", "the isolation forest finds patterns no rule names"], ["Real rates unknown", "until 8 weeks of shadow next to the old system"], ["Labels are 30–90 days late", "so known attacks are replayed every 5 minutes: a page within 11"]];
  points.forEach(([head, body], i) => card(s, { x: 6.2, y: 1.15 + i * 1.28, w: 3.3, h: 1.13, head, body, bodySize: 13 }));
}

section("Resilience and security");

{
  const s = slide("CONTENT", "Card numbers stop at ingestion", `About 1 minute 15. Day 10: ADR-018, ADR-019, ADR-020; PCI DSS mapping; audit, Day 6.
Security starts with the data. Transaction-ingestion turns the card number into a keyed hash, and no service after it can turn it back. Eleven of the twelve services never see a card number. That is the strongest control we have, because the PCI DSS scope shrinks to ingestion and the gateway in front of it.
Every call between services uses mutual TLS. The policies are generated from one matrix, and we tested them in a cluster: of 238 combinations of caller and method, the 20 we intended were allowed and the other 218 refused.
India's data stays in India. The brief puts the disaster recovery site in Singapore; RBI rules do not allow that, so the second region is Hyderabad.
Every decision and every rule or model change goes into a hash chain, anchored daily outside the database. PCI DSS, RBI and GDPR are mapped requirement by requirement.`);
  box(s, { x: 0.5, y: 1.15, w: 3.0, h: 3.85, fill: { color: C.ink } });
  text(s, "11 of 12", { x: 0.75, y: 1.45, w: 2.6, h: 0.8, fontSize: 40, bold: true, color: C.accent });
  text(s, "services never see a card number, only a keyed hash. PCI DSS scope: ingestion and the gateway in front of it.", { x: 0.75, y: 2.35, w: 2.55, h: 1.7, fontSize: 15, color: C.white });
  text(s, "ADR-018", { x: 0.75, y: 4.45, w: 2.5, h: 0.3, fontSize: 10, bold: true, color: C.pale });
  const items = [
    "mTLS on every call: 238 caller and method pairs tested, 20 allowed, 218 refused (MEASURED)",
    "India's data stays in India: second region Hyderabad, not Singapore (RBI)",
    "Every decision and every change in a hash chain, anchored daily outside the database",
    "PCI DSS v4.0.1, RBI and GDPR mapped requirement by requirement",
  ];
  items.forEach((body, i) => numbered(s, { x: 3.85, y: 1.3 + i * 0.95, w: 5.65, n: i + 1, body }));
}

{
  const s = slide("CONTENT", "Built to fail safely", `About 1 minute 15. Fallbacks, Day 8; chaos and DR, Day 14; ADR-029.
The table shows what happens when an engine is lost. The pattern is the same: we keep deciding, we decide more strictly, and someone is paged. Only risk-scoring fails closed, because two places deciding would be worse.
We tested this. In a local Kubernetes cluster under constant load we did a rolling update, a blue-green release, and killed pods, cut the network and stopped Redis. Of 39,178 calls none went unanswered.
For a whole region, each market has a warm standby in a second region of the same country. Failover is automatic; we estimate 155 seconds against the 300-second RTO of the brief. That is an estimate until we run the game day.`);
  table(s, [
    ["Lost", "What the platform does", "Alert"],
    ["anomaly-detection", "Rules decide; approval limit 200 → 20", "P1"],
    ["graph-analysis", "+50 points margin; never a decline alone", "P2"],
    ["feature-store", "Model uses medians; limit 20", "P1"],
    ["rule-engine", "Model and graph decide; limit 20", "P1"],
    ["risk-scoring", "Fails closed: the acquirer retries", "P1"],
  ], { x: 0.5, y: 1.15, w: 5.6, colW: [1.65, 3.35, 0.6], fontSize: 13, rowH: 0.48 });
  box(s, { x: 0.5, y: 4.2, w: 5.6, h: 0.8, fill: { color: C.mist } });
  text(s, [{ text: "The pattern: ", options: { bold: true } }, { text: "keep deciding, decide more strictly, page a person." }], { x: 0.7, y: 4.2, w: 5.2, h: 0.8, fontSize: 15, valign: "middle" });
  stat(s, { x: 6.5, y: 1.05, w: 3.0, value: "0 of 39,178", label: "calls unanswered: releases, pod loss, network cut, Redis loss", tag: "MEASURED, k3s", size: 30 });
  stat(s, { x: 6.5, y: 3.0, w: 3.0, value: "155 s", label: "automatic region failover against an RTO of 300 s [PDF p.17]", tag: "ESTIMATE · game day open", size: 30, color: C.accent });
}

section("Operational readiness");

{
  const s = slide("CONTENT", "Problems page a person in minutes", `About 1 minute. Days 12 to 14; ADR-023 to ADR-028.
Target 2013 is the warning: the alerts fired and nobody acted. Here every alert is tested, 182 test cases for 76 alerts, and an alert names its consequences, so one cause pages once. Every P1 and P2 has a runbook.
Every five minutes a probe replays known attacks through the live system; if the platform stops catching them, someone is paged within eleven minutes.
One trace follows a payment across eight services and Kafka; every decision that is not a plain approval is kept.
Releases go through seven stages. If more than half the monthly error budget is used, only canary releases are allowed. Images are small and locked down. And the team size fits the brief: 31 engineers in eight teams.`);
  const cells = [
    ["76 alerts", "182 tests; one cause pages once; a runbook for every P1 and P2"],
    ["5 min", "known attacks replayed through the live path; a page within 11 minutes"],
    ["38 spans", "one trace across 8 services and Kafka; every non-approval kept"],
    ["7 stages", "CI/CD with an error budget gate: above 50% used, canaries only"],
    ["< 100 MB", "eight images compressed, 78.8–98.3 MB; distroless, user 1000 (MEASURED)"],
    ["31 engineers", "8 teams of 3–5 own the 12 services (ASSUMED)"],
  ];
  cells.forEach(([value, label], i) => {
    const x = 0.5 + (i % 3) * 3.1, y = 1.15 + Math.floor(i / 3) * 1.98;
    box(s, { x, y, w: 2.8, h: 1.8, fill: { color: C.mist } });
    text(s, value, { x: x + 0.2, y: y + 0.12, w: 2.4, h: 0.6, fontSize: 26, bold: true, color: i === 1 ? C.accent : C.ink, valign: "bottom" });
    text(s, label, { x: x + 0.2, y: y + 0.8, w: 2.45, h: 0.9, fontSize: 13 });
  });
}

{
  const s = slide("CONTENT", "0.17 US cents a payment", `About 1 minute. Cost model, Day 14: an Excel workbook with 827 formulas, recalculated and checked against Python. Prices are AWS list prices; the loss reductions are assumptions.
Three regions cost about 122,000 dollars a month at today's volume, 0.17 cents a payment. The chart is the CFO's question about scaling: ten times the payments cost 1.6 times as much, so a payment costs 16 percent of today's.
By my assumption the legacy system costs a tenth less per payment today, but it cannot grow.
The return: if the platform brings quarterly losses from 53 crore back to 30, 18 or 12, it pays back in 2.8, 1.8 or 1.5 months after the cut-over. The largest uncertainty is the Neo4j licence, 60,000 dollars a year per region.`);
  s.addChart(pres.charts.BAR, [{ name: "US cents per payment", labels: ["Today (1×)", "3× payments", "10× payments"], values: [0.167, 0.063, 0.027] }], {
    x: 0.5, y: 1.15, w: 4.6, h: 3.8, barDir: "col", chartColors: [C.ink2],
    showValue: true, dataLabelPosition: "outEnd", dataLabelFormatCode: '0.000', dataLabelFontSize: 12, dataLabelFontFace: FONT, dataLabelColor: C.text,
    valAxisHidden: true, valGridLine: { style: "none" }, catGridLine: { style: "none" }, valAxisMinVal: 0, valAxisMaxVal: 0.2,
    catAxisLabelFontSize: 12, catAxisLabelFontFace: FONT, catAxisLabelColor: C.text, showLegend: false,
    showTitle: true, title: "US cents per payment (ESTIMATE, list prices)", titleFontSize: 12, titleFontFace: FONT, titleColor: C.muted,
  });
  stat(s, { x: 5.5, y: 1.05, w: 4.0, value: "121,806 USD", label: "a month for three cells at today's volume", tag: "ESTIMATE", size: 28 });
  table(s, [["Losses a quarter", "Payback"], ["53 → 30 crore", "2.8 months"], ["53 → 18 crore", "1.8 months"], ["53 → 12 crore", "1.5 months"]],
    { x: 5.5, y: 2.95, w: 4.0, colW: [2.2, 1.8], fontSize: 13 });
  text(s, "Loss reductions ASSUMED; Neo4j licence the largest uncertainty", { x: 5.5, y: 4.65, w: 4.0, h: 0.3, fontSize: 10, color: C.muted });
}

section("Risk mitigation");

{
  const s = slide("CONTENT", "No big bang: shadow first", `About 1 minute. Migration, Day 2: Strangler Fig, about 40 weeks, durations assumed.
We never switch everything at once. Phase 0 builds the foundations. Phase 1 moves audit and reference data, which carry no decisions. Phase 2 runs the full decision path in shadow: it scores every live payment without influencing the outcome, and we compare it with the old system rule by rule.
Only then does authority move, by share of cards: 1, 5, 25, 50 and 100 percent, chosen by a keyed hash so one card is never decided by both systems. Each step must hold seven days inside the SLA.
Every phase has an exit gate and a way back.`);
  const phases = [["0", "Foundations", 6], ["1", "Audit, reference data", 4], ["2", "Shadow decisions", 8], ["3", "Cut-over by share", 8], ["4", "Cases, notification", 6], ["5", "Retire monolith", 8]];
  let x = 0.5;
  for (const [n, label, weeks] of phases) {
    const w = (9.0 * weeks) / 40;
    const asked = Number(n) <= 2;
    s.addShape(pres.shapes.RECTANGLE, { x, y: 1.65, w: w - 0.05, h: 1.15, fill: { color: asked ? C.accent : C.ink2 }, line: { type: "none" } });
    text(s, [{ text: `${n}  ${label}`, options: { bold: true, breakLine: true } }, { text: `${weeks} weeks`, options: { fontSize: 11 } }],
      { x: x + 0.08, y: 1.65, w: w - 0.2, h: 1.15, fontSize: 12, color: C.white, valign: "middle" });
    x += w;
  }
  text(s, "Asked today: phases 0–2, 18 weeks, no customer impact", { x: 0.5, y: 1.2, w: 9.0, h: 0.35, fontSize: 14, bold: true, color: C.accent });
  const cards = [["Shadow before authority", "scores every live payment, changes no outcome"],
    ["Cut-over by share of cards", "1, 5, 25, 50, 100%; a keyed hash picks the cards"], ["A gate and a way back", "each step holds 7 days inside the SLA"]];
  cards.forEach(([head, body], i) => card(s, { x: 0.5 + i * 3.1, y: 3.15, w: 2.8, h: 1.5, head, body, bodySize: 15 }));
}

{
  const s = slide("CONTENT", "Risks we know, and how we handle them", `About 1 minute. Master Document section 13.
I will not pretend this is finished. Five things are not proven yet.
Nothing has run in a cloud, so failover time and cross-region lag are estimates: a game day in Phase 0 settles that.
All detection figures come from synthetic data: the eight-week shadow phase measures the real ones before any cut-over.
Labels are late: hence the attack replay.
The Neo4j licence is the largest cost assumption: the community edition is a fallback with slower recovery.
And the 10-millisecond feature deadline was tight on a laptop: we measure it on production nodes in Phase 0. If it misses, decisions stay correct but stricter.`);
  table(s, [
    ["Risk", "Consequence", "How we handle it"],
    ["Nothing has run in a cloud", "Failover time and costs are ESTIMATE", "Game day in Phase 0, before any cut-over"],
    ["Detection data is synthetic", "Real rates unknown", "8 weeks of shadow against the old system's outcomes"],
    ["Labels arrive 30–90 days late", "Model decay seen late", "Attack replay every 5 minutes; drift checked hourly"],
    ["Neo4j licence (ASSUMED)", "Largest single cost line", "Community edition as fallback, slower recovery"],
    ["10 ms feature deadline", "Tight on a laptop", "Measure on production nodes; a miss makes decisions stricter"],
  ], { x: 0.5, y: 1.15, w: 9.0, colW: [2.6, 2.5, 3.9], fontSize: 14, rowH: 0.6 });
}

{
  const s = slide("DARK", "Decisions requested today", `About 1 minute, then questions.
Three decisions.
First, approve phases 0 to 2: eighteen weeks in which the old system keeps deciding, so there is no risk to customers. At the end we know the real detection and false positive rates.
Second, approve the Neo4j Enterprise licence, or accept the community edition with slower recovery for the graph.
Third, agree the gate for the cut-over: the shadow must agree with the expected rule outcomes 99.9 percent of the time over fourteen days, and stay within 100 milliseconds.
Thank you. I am happy to take your questions.`);
  const items = ["Approve phases 0–2: 18 weeks, the old system keeps deciding",
    "Approve the Neo4j Enterprise licence (60,000 USD a year per cell, ASSUMED) or accept slower graph recovery",
    "Agree the cut-over gate: 99.9% agreement on rule outcomes over 14\u00a0days, p99 within 100\u00a0ms"];
  items.forEach((body, i) => numbered(s, { x: 0.6, y: 3.05 + i * 0.68, w: 8.8, n: i + 1, body, dark: true, size: 16 }));
}

section("Backup");

{
  const s = slide("CONTENT", "Backup: answers by Board member", `Backup, for questions. Master Document section 12 lists the document for every question of p.19.`, { timed: false });
  table(s, [
    ["Member", "Question", "Answer, and where"],
    ["CTO", "Clean boundaries? 10× load?", "12 services, no call cycle (checked); Kafka and cost sized to 10× (Days 2, 4, 14)"],
    ["CRO", "All vectors? Unknown attacks? Explainable?", "20 rules, model without labels, graph rings; explanation in every decision (Days 7–9)"],
    ["VP Engineering", "Can 30–40 engineers run it? Safe releases?", "31 engineers in 8 teams; canary, blue-green, rolling, error budget gate (Days 2, 14)"],
    ["Compliance", "Immutable audit? Card data? Reports?", "Hash chain with daily anchor; PCI scope ingestion and gateway; RBI, PCI, GDPR mapped (Days 6, 10)"],
    ["CFO", "Cost, ROI, build or buy?", "121,806 USD a month; payback 1.5–2.8 months; managed Kafka, PostgreSQL, Redis bought (Day 14)"],
  ], { x: 0.5, y: 1.15, w: 9.0, colW: [1.5, 2.9, 4.6], fontSize: 13, rowH: 0.62 });
}

{
  const s = slide("CONTENT", "Backup: five errors found in the brief", `Backup. ERROR_DETECTION.md gives the evidence for each, and twelve further findings.`, { timed: false });
  table(s, [
    ["Page", "Error", "Correction in this design"],
    ["p.24", "Cosmos velocity counter partitioned by country hides a card's other countries", "Keyed by card; countries counted per card"],
    ["pp.15, 17, 33", "Detection rate as an hourly or weekly signal, labels 30–90 days late", "Attack replay every 5 minutes (ADR-024)"],
    ["p.26", "Amazon QLDB as audit store: support ended 31 July 2025", "PostgreSQL hash chain, anchored (ADR-009)"],
    ["p.13", "\"PCI DSS mandates network segmentation\": the standard says it does not", "Segmentation used to reduce scope, and tested"],
    ["p.17 vs p.6", "Tier 1 leaves out anomaly detection, which p.6 puts on the critical path", "Every decision-path service is tier 1 (ADR-029)"],
  ], { x: 0.5, y: 1.15, w: 9.0, colW: [1.2, 4.4, 3.4], fontSize: 13, rowH: 0.62 });
}

// ---------------------------------------------------------------------------------------------------------- output
function speakerNotes() {
  const words = (t) => t.split(/\s+/).filter(Boolean).length;
  const timed = slides.filter((s) => s.timed);
  const minutes = timed.reduce((m, s) => m + words(s.notes) / WORDS_PER_MINUTE, 0);
  const lines = ["# Board presentation: speaker notes", "",
    `Generated by samples/assembly/build_deck.cjs with the deck [${path.basename(OUT)}.pptx](${path.basename(OUT)}.pptx). ` +
    `${timed.length} timed slides, ${minutes.toFixed(1)} minutes at ${WORDS_PER_MINUTE} words a minute (limit ${LIMIT_MINUTES}, brief p.36); backup slides for questions.`, ""];
  slides.forEach((s, i) => lines.push(`## ${i + 1}. ${s.title}${s.timed ? ` (${(words(s.notes) / WORDS_PER_MINUTE).toFixed(1)} min)` : " (backup)"}`, "", s.notes, ""));
  return { text: lines.join("\n"), minutes, timed: timed.length };
}

(async () => {
  const notes = speakerNotes();
  const problems = [];
  if (notes.minutes > LIMIT_MINUTES) problems.push(`the notes need ${notes.minutes.toFixed(1)} minutes; the limit is ${LIMIT_MINUTES}`);
  if (process.argv.includes("--check")) {
    // The .pptx carries the time it was written, so only the notes and the presence of the files are compared.
    for (const f of [`${OUT}.pptx`, `${OUT}.pdf`]) if (!fs.existsSync(f)) problems.push(`${f} is missing: run node samples/assembly/build_deck.cjs --pdf`);
    const old = fs.existsSync("presentation/speaker-notes.md") ? fs.readFileSync("presentation/speaker-notes.md", "utf8") : "";
    if (old !== notes.text) problems.push("presentation/speaker-notes.md differs from the deck: run node samples/assembly/build_deck.cjs --pdf");
    problems.forEach((p) => console.error(p));
    console.log(`${slides.length} slides, ${notes.timed} timed, ${notes.minutes.toFixed(1)} minutes of notes; ${problems.length} problems`);
    process.exit(problems.length ? 1 : 0);
  }
  if (problems.length) {
    problems.forEach((p) => console.error(p));
    process.exit(1);
  }
  fs.mkdirSync("presentation", { recursive: true });
  // pptxgenjs writes folder entries into the ZIP; some cloud drives then refuse the file. Copy the files only.
  const JSZip = require(require.resolve("jszip", { paths: [require.resolve("pptxgenjs")] }));
  const written = await JSZip.loadAsync(await pres.write({ outputType: "nodebuffer" }));
  const clean = new JSZip();
  for (const entry of Object.values(written.files).filter((e) => !e.dir)) {
    clean.file(entry.name, await entry.async("nodebuffer"), { createFolders: false, date: entry.date });
  }
  fs.writeFileSync(`${OUT}.pptx`, await clean.generateAsync({ type: "nodebuffer", compression: "DEFLATE" }));
  fs.writeFileSync("presentation/speaker-notes.md", notes.text);
  console.log(`${OUT}.pptx: ${slides.length} slides, ${notes.timed} timed, ${notes.minutes.toFixed(1)} minutes of notes`);
  if (process.argv.includes("--pdf")) {
    execFileSync("docker", ["run", "--rm", "-v", `${path.resolve("presentation")}:/work`, "swe2c/impress:local", `/work/${path.basename(OUT)}.pptx`], { stdio: "inherit" });
    console.log(`${OUT}.pdf`);
  }
})();
