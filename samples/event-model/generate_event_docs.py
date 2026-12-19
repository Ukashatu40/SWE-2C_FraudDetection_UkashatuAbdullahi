"""Generate the event catalogue and the Event Storming diagrams from configs/events/event-model.yaml (Day 6).

Writes docs/04-events/event-catalogue.md, diagrams/event-storming/00-overview.md and one diagram per stage.
Colour key: blue command, orange event, purple policy, green read model, pink external system, light blue role,
yellow aggregate (subgraph), dashed grey is a node that belongs to another stage.

Usage (repository root): python samples/event-model/generate_event_docs.py
Needs: pip install pyyaml. Render each diagram at mermaid.live (or run the Node checker) and export SVG and PNG.
"""
import collections
import os
import re
import yaml

model = yaml.safe_load(open("configs/events/event-model.yaml"))
topics = {t["name"]: t for t in yaml.safe_load(open("configs/kafka/topics.yaml"))["topics"]}
events = {e["name"]: e for e in model["events"]}
cmds = {c["name"]: c for c in model["commands"]}
pols = {p["id"]: p for p in model["policies"]}
aggs = model["aggregates"]
rms = {r["id"]: r for r in model["read_models"]}
STAGES = ["ingestion", "detection", "decision", "stepup", "case", "card", "chargeback", "saga", "notification",
          "profile", "reference", "rules", "models", "audit", "security"]
TITLES = {"ingestion": "Transaction ingestion and enrichment", "detection": "Detection signals", "decision": "Risk decision",
          "stepup": "Step-up authentication", "case": "Case management", "card": "Card actions", "chargeback": "Chargebacks",
          "saga": "Saga lifecycle", "notification": "Notification", "profile": "Customer profile", "reference": "Reference data",
          "rules": "Rule lifecycle", "models": "Model lifecycle", "audit": "Audit and compliance", "security": "API security"}
STYLE = """  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333"""

def nid(prefix, name):
    return prefix + "_" + re.sub(r"[^A-Za-z0-9]", "_", name)

def esvc(e):
    s = e.get("service")
    return "any service" if s == "any" else (", ".join(s) if isinstance(s, list) else (s or aggs[e["aggregate"]]))

def consumers(n):
    e = events[n]
    out = [p["id"] for p in pols.values() if n in p["when"]] + [r["id"] for r in rms.values() if n in r["fed_by"]]
    if "saga" in e:
        out.append("saga " + (e["saga"] if isinstance(e["saga"], str) else " and ".join(e["saga"])))
    if "audit" in e:
        out.append("audit chain")
    if not out and "terminal" in e:
        out.append("terminal: " + e["terminal"])
    return out

def trig_text(c):
    parts = []
    for k, v in c["trigger"].items():
        parts.append(f"{k}: " + (", ".join(v) if isinstance(v, list) else v))
    return "; ".join(parts)

# ---------- catalogue ----------
L = ["# Event catalogue (generated)", "",
     "Generated from configs/events/event-model.yaml by samples/event-model/generate_event_docs.py. Do not edit by hand.", "",
     "## Summary", "",
     "| Item | Count |", "|---|---:|",
     f"| Domain events | {len(events)} |", f"| Commands | {len(cmds)} |", f"| Policies | {len(pols)} |",
     f"| Aggregates | {len(aggs)} |", f"| Read models | {len(rms)} |",
     f"| Events published to Kafka | {sum(1 for e in events.values() if 'kafka' in e)} |",
     f"| External systems | {len(model['external_systems'])} |", ""]
L += ["## Events by stage", ""]
for st in STAGES:
    es = [e for e in model["events"] if e["stage"] == st]
    L += [f"### {TITLES[st]} ({len(es)})", "", "| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |", "|---|---|---|---|---|---|---|"]
    for e in es:
        L.append(f"| {e['name']} | {e['aggregate']} | {esvc(e)} | {e['command']} | {e.get('kafka', '')} | {e.get('audit', '')} | {'; '.join(consumers(e['name']))} |")
    L.append("")
L += ["## Commands", "", "| Command | Aggregate or service | Trigger |", "|---|---|---|"]
for c in model["commands"]:
    L.append(f"| {c['name']} | {c.get('aggregate') or c.get('service')} | {trig_text(c)} |")
L += ["", "## Policies (whenever event, then command)", "", "| Policy | When | Then | Note |", "|---|---|---|---|"]
for p in model["policies"]:
    L.append(f"| {p['id']} | {', '.join(p['when'])} | {p['then']} | {p['note']} |")
L += ["", "## Aggregates", "", "| Aggregate | Owning service | Events |", "|---|---|---:|"]
cnt = collections.Counter(e["aggregate"] for e in events.values())
for a, s in aggs.items():
    L.append(f"| {a} | {s} | {cnt[a]} |")
L += ["", "## Read models", "", "| Id | Name | Owner | Refresh | Fed by |", "|---|---|---|---|---|"]
for r in model["read_models"]:
    L.append(f"| {r['id']} | {r['name']} | {r['owner']} | {r['refresh']} | {', '.join(r['fed_by'])} |")
L += ["", "## External integration points", "", "| System | Events | Commands triggered by it |", "|---|---|---|"]
for x in model["external_systems"]:
    ev = [n for n, e in events.items() if x in e.get("ext", [])]
    cm = [c["name"] for c in model["commands"] if c["trigger"].get("external") == x]
    L.append(f"| {x} | {', '.join(ev)} | {', '.join(cm)} |")
L += ["", "## Kafka mapping", "", "| Topic | Events |", "|---|---|"]
tmap = collections.defaultdict(list)
for n, e in events.items():
    if "kafka" in e:
        tmap[e["kafka"]].append(n)
for t in topics:
    if t in tmap:
        L.append(f"| {t} | {', '.join(tmap[t])} |")
L += ["", "## Audit coverage [PDF p.26]", "", "| Audit type | Events |", "|---|---|"]
amap = collections.defaultdict(list)
for n, e in events.items():
    if "audit" in e:
        amap[e["audit"]].append(n)
for a, ns in sorted(amap.items()):
    L.append(f"| {a} | {', '.join(ns)} |")
os.makedirs("docs/04-events", exist_ok=True)
open("docs/04-events/event-catalogue.md", "w").write("\n".join(L) + "\n")

# ---------- stage diagrams ----------
def stage_diagram(st):
    es = [e for e in model["events"] if e["stage"] == st]
    en = {e["name"] for e in es}
    cs = {e["command"] for e in es}
    edges, ghosts = [], {}
    by_agg = collections.OrderedDict()
    for e in es:
        by_agg.setdefault(e["aggregate"], {"events": [], "cmds": []})["events"].append(e)
    for e in es:
        d = by_agg[e["aggregate"]]
        if e["command"] not in d["cmds"]:
            d["cmds"].append(e["command"])
    out = ["flowchart TB"]
    for a, d in by_agg.items():
        out.append(f'  subgraph {nid("AG", a)}["Aggregate: {a} ({aggs[a]})"]')
        for c in d["cmds"]:
            out.append(f'    {nid("C", c)}["{c}"]:::cmd')
        for e in d["events"]:
            lab = e["name"] + (f'<br/>{e["kafka"]}' if "kafka" in e else "")
            out.append(f'    {nid("E", e["name"])}(["{lab}"]):::evt')
        out.append("  end")
    for e in es:
        edges.append(f'  {nid("C", e["command"])} --> {nid("E", e["name"])}')
        for x in e.get("ext", []):
            ghosts[nid("X", x)] = f'  {nid("X", x)}{{{{"{x}"}}}}:::ext'
            edges.append(f'  {nid("E", e["name"])} -.-> {nid("X", x)}')
        for r in rms.values():
            if e["name"] in r["fed_by"]:
                ghosts[nid("R", r["id"])] = f'  {nid("R", r["id"])}[("{r["id"]}")]:::rm'
                edges.append(f'  {nid("E", e["name"])} --> {nid("R", r["id"])}')
    for c in sorted(cs):
        for kind, ref in cmds[c]["trigger"].items():
            if kind == "actor":
                ghosts[nid("A", ref)] = f'  {nid("A", ref)}(["{ref}"]):::act'
                edges.append(f'  {nid("A", ref)} --> {nid("C", c)}')
            elif kind == "external":
                ghosts[nid("X", ref)] = f'  {nid("X", ref)}{{{{"{ref}"}}}}:::ext'
                edges.append(f'  {nid("X", ref)} --> {nid("C", c)}')
            elif kind in ("scheduler", "system", "saga"):
                lab = {"scheduler": "schedule", "system": "system", "saga": "saga"}[kind] + ": " + (ref if isinstance(ref, str) else " or ".join(ref))
                ghosts[nid("T", c)] = f'  {nid("T", c)}["{lab}"]:::act'
                edges.append(f'  {nid("T", c)} --> {nid("C", c)}')
            elif kind == "policy":
                for pid in ref:
                    p = pols[pid]
                    ghosts[nid("P", pid)] = f'  {nid("P", pid)}{{"{pid}"}}:::pol'
                    edges.append(f'  {nid("P", pid)} --> {nid("C", c)}')
                    for w in p["when"]:
                        if w not in en:
                            ghosts[nid("G", w)] = f'  {nid("G", w)}(["{w}<br/>stage: {events[w]["stage"]}"]):::ghost'
                        edges.append(f'  {nid("E" if w in en else "G", w)} --> {nid("P", pid)}')
    for n in sorted(en):
        for p in pols.values():
            if n in p["when"]:
                ghosts[nid("P", p["id"])] = f'  {nid("P", p["id"])}{{"{p["id"]}"}}:::pol'
                edges.append(f'  {nid("E", n)} --> {nid("P", p["id"])}')
                t = p["then"]
                if t in cs:
                    target = nid("C", t)
                else:
                    where = f'stage: {events[cmds_events[t]]["stage"]}' if t in cmds_events else "silent command"
                    target = nid("GC", t)
                    ghosts[target] = f'  {target}["{t}<br/>{where}"]:::ghost'
                edges.append(f'  {nid("P", p["id"])} --> {target}')
    out += list(ghosts.values()) + list(dict.fromkeys(edges)) + [STYLE]
    return out

cmds_events = {}
for e in model["events"]:
    cmds_events.setdefault(e["command"], e["name"])
os.makedirs("diagrams/event-storming", exist_ok=True)
for i, st in enumerate(STAGES, 1):
    es = [e for e in model["events"] if e["stage"] == st]
    body = "\n".join(stage_diagram(st))
    doc = (f"# Event Storming: {TITLES[st]}\n\nGenerated from configs/events/event-model.yaml. {len(es)} events. "
           "Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.\n\n"
           f"```mermaid\n{body}\n```\n")
    open(f"diagrams/event-storming/{i:02d}-{st}.md", "w").write(doc)

# ---------- overview ----------
ov = ["flowchart LR"]
by_svc = collections.OrderedDict()
for a, s in aggs.items():
    by_svc.setdefault(s, []).append(a)
for s, al in by_svc.items():
    ov.append(f'  subgraph {nid("SV", s)}["{s}"]')
    for a in al:
        ov.append(f'    {nid("AGG", a)}["{a}<br/>{cnt[a]} events"]:::agg')
    ov.append("  end")
edges = []
for p in model["policies"]:
    tgt = cmds[p["then"]].get("aggregate")
    tnode = nid("AGG", tgt) if tgt else nid("SV", cmds[p["then"]]["service"])
    for w in p["when"]:
        src = nid("AGG", events[w]["aggregate"])
        edges.append(f'  {src} -->|"{p["id"]}"| {tnode}')
for c in model["commands"]:
    sg = c["trigger"].get("saga")
    for one in ([sg] if isinstance(sg, str) else (sg or [])):
        if c.get("aggregate"):
            edges.append(f'  {nid("AGG", one)} -.->|"saga step"| {nid("AGG", c["aggregate"])}')
for r in model["read_models"]:
    ov.append(f'  {nid("RM", r["id"])}[("{r["id"]}")]:::rm')
    for w in r["fed_by"]:
        edges.append(f'  {nid("AGG", events[w]["aggregate"])} --> {nid("RM", r["id"])}')
ov += list(dict.fromkeys(edges))
ov += ["  classDef agg fill:#fff3a3,stroke:#a89500,color:#000", "  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000"]
open("diagrams/event-storming/00-overview.md", "w").write(
    "# Event Storming: overview of aggregates, policies and read models\n\nGenerated from configs/events/event-model.yaml. "
    "Arrows labelled PO-... are policies (when an event of one aggregate happens, a command runs on another). Dashed arrows are saga steps.\n\n"
    "```mermaid\n" + "\n".join(ov) + "\n```\n")
print("wrote docs/04-events/event-catalogue.md and", len(STAGES) + 1, "diagrams in diagrams/event-storming/")