"""Generate the CQRS read model document, the consistency register and one topology diagram per read model (Day 6).

Writes docs/04-events/cqrs-read-models.md, docs/04-events/consistency-register.md and diagrams/cqrs/<id>.md.
Usage (repository root): python samples/event-model/generate_read_model_docs.py   Needs: pip install pyyaml.
"""
import os
import re
import sys
import yaml

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from read_model_lib import derive_staleness, human  # noqa: E402

doc = yaml.safe_load(open("configs/events/read-models.yaml"))
model = yaml.safe_load(open("configs/events/event-model.yaml"))
engine = doc["engine"]
ingest = {i["id"]: i for i in doc["ingest"]}
rm_model = {r["id"]: r for r in model["read_models"]}
os.makedirs("diagrams/cqrs", exist_ok=True)
os.makedirs("docs/04-events", exist_ok=True)

def cell(x):
    return str(x).replace("|", "/")

def label(text):
    return re.sub(r'["\[\]{}<>]', " ", str(text))

def diagram(rm):
    out = ["flowchart LR"]
    for n in rm["nodes"]:
        nid, op = n["id"], n["op"]
        if op == "source":
            out.append(f'  {nid}(["{n["topic"]}<br/>{label(", ".join(n["events"]))}"]):::src')
        elif op == "local":
            out.append(f'  {nid}(["events of this service<br/>{len(n["events"])} events"]):::src')
        elif op == "batch":
            out.append(f'  {nid}{{{{"batch {label(n["schedule"])}<br/>reads {label(", ".join(n["reads"]))}"}}}}:::batch')
        elif op == "sink":
            outs = [o for o in rm["outputs"] if o["node"] == nid]
            extra = "".join(f'<br/>{label(o["name"])}: {o["class"]}, up to {human(o["max_staleness_s"])}' for o in outs)
            out.append(f'  {nid}[("{n["store"]}: {n["table"]}{extra}")]:::store')
        else:
            detail = ""
            if op == "window":
                w = n["window"]
                detail = f'<br/>{w["type"]} {w["size_s"]} s, grace {w["grace_s"]} s'
            if op == "join":
                j = n["join"]
                detail = f'<br/>{j["type"]}, within {j["within_s"]} s, grace {j["grace_s"]} s'
            if op == "punctuate":
                detail = f'<br/>every {n["period_s"]} s'
            if "detail" in n and op in ("rekey", "map", "flatmap", "table", "aggregate", "punctuate", "join", "filter"):
                detail += f'<br/>{label(n["detail"])[:70]}'
            out.append(f'  {nid}["{op}{detail}"]:::proc')
    for n in rm["nodes"]:
        for i in n.get("inputs", []):
            out.append(f"  {i} --> {n['id']}")
    out += ["  classDef src fill:#ffc58a,stroke:#b35c00,color:#000", "  classDef proc fill:#bcd7ff,stroke:#2b5fa8,color:#000",
            "  classDef batch fill:#d9c2f0,stroke:#6b3fa0,color:#000", "  classDef store fill:#bfe3bf,stroke:#2e7d32,color:#000"]
    return "\n".join(out)

L = ["# CQRS read models (generated)", "", "Generated from configs/events/read-models.yaml by samples/event-model/generate_read_model_docs.py. Do not edit by hand.", "",
     "## Engine and rules", "",
     f"- **Engine**: {engine['name']} embedded in the {engine['host_service']} service, {engine['processing_guarantee']}, commit interval {engine['commit_interval_ms']} ms, sink flush {engine['sink_flush_ms']} ms.",
     f"- **State**: {engine['state_store']}",
     f"- **Sinks**: {engine['sink_semantics']}",
     f"- **Late data**: {engine['late_data']}",
     f"- **Replay**: {engine['replay']}", "",
     "## Raw ingest tables", "",
     "| Id | Topic | Events | Table | Retention (days) | Why |", "|---|---|---|---|---:|---|"]
for i in doc["ingest"]:
    L.append(f"| {i['id']} | {i['topic']} | {', '.join(i['events'])} | {i['table']} | {i['retention_days']} | {cell(i['why'])} |")
for rm in doc["read_models"]:
    m = rm_model[rm["id"]]
    L += ["", f"## {rm['id']}: {m['name']}", "", f"Kind: {rm['kind']}. Owner: {rm['owner']}. Refresh in the event model: {m['refresh']}.", "",
          f"Purpose: {rm['purpose']}", "", f"Query side: {rm['query']}", "", f"Limit to know: {rm['note']}", "",
          "### Topology", "", "| Node | Op | Inputs | Detail |", "|---|---|---|---|"]
    for n in rm["nodes"]:
        d = n.get("detail", "")
        if n["op"] == "source":
            d = f"{n['topic']}: {', '.join(n['events'])}"
        if n["op"] == "window":
            d = f"{n['window']['type']} {n['window']['size_s']} s, grace {n['window']['grace_s']} s"
        if n["op"] == "join":
            d = f"{n['join']['type']} within {n['join']['within_s']} s, grace {n['join']['grace_s']} s. {d}"
        if n["op"] == "batch":
            d = f"{n['schedule']}, reads {', '.join(n['reads'])}. {d}"
        if n["op"] == "sink":
            d = f"{n['store']}.{n['table']}. {d}"
        L.append(f"| {n['id']} | {n['op']} | {', '.join(n.get('inputs', []))} | {cell(d)} |")
    L += ["", "### Outputs and staleness", "", "| Output | Class | Emit | Derived lower bound | Declared maximum |", "|---|---|---|---:|---:|"]
    for o in rm["outputs"]:
        L.append(f"| {o['name']} | {o['class']} | {o['emit']} | {human(derive_staleness(rm, o, engine))} | {human(o['max_staleness_s'])} |")
    L += ["", f"Rebuild: {rm['rebuild']}", "", f"Diagram: diagrams/cqrs/{rm['id']}.md"]
    open(f"diagrams/cqrs/{rm['id']}.md", "w").write(f"# {rm['id']}: topology\n\nGenerated from configs/events/read-models.yaml.\n\n```mermaid\n{diagram(rm)}\n```\n")
open("docs/04-events/cqrs-read-models.md", "w").write("\n".join(L) + "\n")

R = ["# Consistency register (generated)", "", "Generated from configs/events/read-models.yaml. Do not edit by hand.", "",
     "Every place where a copy of the data lags its source, with the longest lag the design accepts, what a reader can get wrong because of it, and how that is contained. Values marked ASSUMED or TARGET are design inputs, not measurements.", "",
     "| Id | Area | Source | Derived | Mechanism | Class | Maximum staleness | Basis | Metric | Effect if stale | Mitigation |", "|---|---|---|---|---|---|---:|---|---|---|---|"]
for r in doc["register"]:
    R.append(f"| {r['id']} | {r['area']} | {cell(r['source'])} | {cell(r['derived'])} | {cell(r['mechanism'])} | {r['class']} | {human(r['max_staleness_s'])} | {cell(r['basis'])} | {r['metric']} | {cell(r['effect'])} | {cell(r['mitigation'])} |")
k = 0
for rm in doc["read_models"]:
    for o in rm["outputs"]:
        k += 1
        R.append(f"| CR-RM-{k:02d} | {rm['id']} | {cell(', '.join(sorted({e for n in rm['nodes'] if n['op'] in ('source', 'local') for e in n['events']}) or ['batch inputs']))} | {o['name']} | {rm['kind']}, {o['emit']} | {o['class']} | {human(o['max_staleness_s'])} | derived {human(derive_staleness(rm, o, engine))} | {rm['id'].lower().replace('-', '_')}_lag_seconds | Readers see values up to {human(o['max_staleness_s'])} old. See the limits in docs/04-events/cqrs-read-models.md. | Alert when the lag metric exceeds the declared maximum. |")
open("docs/04-events/consistency-register.md", "w").write("\n".join(R) + "\n")
print(f"wrote docs/04-events/cqrs-read-models.md, docs/04-events/consistency-register.md and {len(doc['read_models'])} diagrams in diagrams/cqrs/")