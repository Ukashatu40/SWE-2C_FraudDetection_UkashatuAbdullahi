"""Generate the saga document and diagrams from configs/events/sagas.yaml (Day 6).

Writes docs/04-events/sagas.md, a state machine diagram per orchestrated saga and a sequence diagram per scenario in
diagrams/sequence/. Usage (repository root): python samples/event-model/generate_saga_docs.py   Needs: pip install pyyaml.
"""
import os
import re
import sys
import yaml

def norm_rpc(name):
    """Service/Method without the package, so fraud.services.v1.X/Y and X/Y compare equal."""
    svc, _, method = str(name).partition("/")
    return svc.split(".")[-1] + "/" + method

def load_rpc_policies(path):
    d = yaml.safe_load(open(path))
    items = None
    for k in ("rpcs", "policies", "methods", "rpc_policies", "calls"):
        v = d.get(k) if isinstance(d, dict) else None
        if isinstance(v, list):
            items = v
            break
        if isinstance(v, dict):
            items = [dict(vv, rpc=kk) for kk, vv in v.items()]
            break
    if items is None:
        sys.exit(f"cannot find the RPC list in {path}; top-level keys are {list(d)}")
    out = {}
    for e in items:
        name = next((e[k] for k in ("rpc", "method", "name") if k in e), None)
        if name is None:
            sys.exit(f"cannot find the RPC name in an entry of {path}; its keys are {list(e)}")
        out[norm_rpc(name)] = e
    return out

doc = yaml.safe_load(open("configs/events/sagas.yaml"))
pol = load_rpc_policies("configs/grpc/service-policies.yaml")
events = {e["name"]: e for e in yaml.safe_load(open("configs/events/event-model.yaml"))["events"]}
P, T, SRC = doc["participants"], doc["command_targets"], doc["event_sources"]
os.makedirs("diagrams/sequence", exist_ok=True)
os.makedirs("docs/04-events", exist_ok=True)

def clean(text):
    return re.sub(r"\s+", " ", re.sub(r"[;:#()\[\]{}<>\"']", " ", str(text))).strip()

def lst(x):
    return x if isinstance(x, list) else [x]

HYB = {"Gateway": "API gateway", "Ingestion": "transaction-ingestion", "Profile": "customer-profile", "Risk": "risk-scoring",
       "Rules": "rule-engine", "ML": "anomaly-detection", "Graph": "graph-analysis"}

def md_cell(x):
    return str(x).replace("|", "/")

def worst(st):
    r, t = st.get("retry"), st.get("timeout_s")
    if not r or not t:
        return ""
    back, b = 0.0, r["initial_backoff_ms"] / 1000
    for _ in range(r["max_attempts"] - 1):
        back += min(b, r.get("max_backoff_ms", 10**9) / 1000)
        b *= r.get("multiplier", 1)
    return f"{r['max_attempts']} attempts x {t} s, worst case {r['max_attempts'] * t + back:.1f} s"

def state_diagram(s):
    out = ["stateDiagram-v2"]
    for t in s["transitions"]:
        evs = ([t["event"]] if "event" in t else []) + t.get("all_of", [])
        lab = ("all of " + " and ".join(evs)) if "all_of" in t else evs[0]
        if t["do"]:
            lab += " then " + " and ".join(t["do"])
        if t.get("guard"):
            lab += " when " + clean(t["guard"])
        for f in lst(t["from"]):
            out.append(f"  {'[*]' if f == 'START' else f} --> {t['to']}: {lab}")
    for st in s["terminal_states"]:
        out.append(f"  {st} --> [*]")
    return "\n".join(out)

def seq_orchestrated(s, sc):
    trans = {t["id"]: t for t in s["transitions"]}
    path = [trans[i] for i in sc["path"]]
    used = {"O"}
    for t in path:
        for ev in ([t["event"]] if "event" in t else []) + t.get("all_of", []):
            if ev != "timeout":
                used.add(SRC[ev])
        for c in t["do"]:
            used.add(T[c])
    order = ["O"] + [k for k in P if k != "O" and k in used]
    out = ["sequenceDiagram"] + [f"  participant {k} as {clean(P[k])}" for k in order]
    for t in path:
        evs = ([t["event"]] if "event" in t else []) + t.get("all_of", [])
        for ev in evs:
            if ev == "timeout":
                out.append("  Note over O: timeout")
            elif SRC[ev] == "O":
                out.append(f"  Note over O: {ev}")
            else:
                out.append(f"  {SRC[ev]}-->>O: {ev}")
        if t.get("guard"):
            out.append(f"  Note over O: {clean(t['guard'])}")
        for c in t["do"]:
            out.append(f"  O->>{T[c]}: {c}")
        out.append(f"  Note over O: state {t['to']}")
    return "\n".join(out)

def seq_hybrid(s, sc):
    steps = {st["id"]: st for st in s["steps"]}
    def dl(st):
        d = pol.get(norm_rpc(st["rpc"]) if "rpc" in st else "", {}).get("deadline_ms")
        return f" deadline {d} ms" if d else ""
    out = ["sequenceDiagram"] + [f"  participant {k} as {v}" for k, v in HYB.items()]
    def call(st, failed):
        name = st["rpc"].split("/")[-1] if "rpc" in st else st["command"]
        lines = [f"  {st['caller']}->>{st['callee']}: {name}{dl(st)}"]
        if st["id"] in failed:
            lines.append(f"  Note over {st['caller']}: {clean(st['on_failure'])}")
        else:
            lines.append(f"  {st['callee']}-->>{st['caller']}: {st['success'][0]}")
        return lines
    f = sc["failed"]
    out += call(steps["TP1"], f)
    out += call(steps["TP2"], f)
    out.append(f"  Ingestion->>Risk: ComputeScore{dl(steps['TP6'])}")
    out.append("  par")
    out += ["  " + x for x in call(steps["TP3"], f)]
    out.append("  and")
    out += ["  " + x for x in call(steps["TP4"], f)]
    out.append("  and")
    out += ["  " + x for x in call(steps["TP5"], f)]
    out.append("  end")
    out.append("  Risk-->>Ingestion: risk_decision_made" + (" degraded" if f else ""))
    out.append("  Ingestion-->>Gateway: decision returned")
    tail = ", ".join(st["policy"] for st in s["steps"] if st["mode"] == "async")
    out.append(f"  Note over Ingestion,Risk: asynchronous tail by policies {tail}")
    return "\n".join(out)

L = ["# Sagas (generated)", "", "Generated from configs/events/sagas.yaml by samples/event-model/generate_saga_docs.py. Do not edit by hand.", "",
     "## Common design", ""]
for k, v in doc["common"].items():
    L.append(f"- **{k.replace('_', ' ')}**: {v}")
n = 0
for s in doc["sagas"]:
    sid = s["id"]
    L += ["", f"## {sid}", "", f"Style: {s['style']}.", ""]
    if "summary" in s:
        L += [s["summary"], ""]
    if "compensation_note" in s:
        L += [f"Compensation: {s['compensation_note']}", ""]
    for key in ("ordering_note", "freeze_policy"):
        if key in s:
            L += [f"{key.replace('_', ' ').capitalize()}: {s[key]}", ""]
    if s["style"] == "hybrid":
        L += ["### Steps", "", "| Step | Name | Mode | Command or policy | RPC | Deadline (ms) | Success events | On failure | Compensation |", "|---|---|---|---|---|---:|---|---|---|"]
        for st in s["steps"]:
            d = pol.get(norm_rpc(st["rpc"]) if "rpc" in st else "", {}).get("deadline_ms", "")
            L.append(f"| {st['id']} | {md_cell(st['name'])} | {st['mode']} | {st.get('command') or st.get('policy')} | {st.get('rpc', '').split('/')[-1]} | {d} | {', '.join(st.get('success', []))} | {md_cell(st.get('on_failure', ''))} | none: {md_cell(st['reason'])} |")
    else:
        L += ["### Steps", "", "| Step | Name | Command | Kind | Emits | Success | Failure | Retry and timeout | If it fails |", "|---|---|---|---|---|---|---|---|---|"]
        for st in s["steps"]:
            L.append(f"| {st['id']} | {md_cell(st['name'])} | {st['command']} | {st['kind']} | {', '.join(st.get('emits', []))} | {', '.join(st['success'])} | {', '.join(st['failure'])} | {worst(st)} | {md_cell(st['failure_handling'])} |")
        L += ["", "### Compensation matrix", "", "| Step | Compensation command | Events | Issued by transitions | Note |", "|---|---|---|---|---|"]
        for st in s["steps"]:
            c = st["compensation"]
            if isinstance(c, dict):
                tr = [t["id"] for t in s["transitions"] if c["command"] in t["do"]]
                note = c.get("note", "") + (f" after {c['after']}" if "after" in c else "")
                L.append(f"| {st['id']} {md_cell(st['name'])} | {c['command']} | {', '.join(c['events'])} | {', '.join(tr)} | {md_cell(note)} |")
            else:
                L.append(f"| {st['id']} {md_cell(st['name'])} | none | | | {md_cell(st['reason'])} |")
        L += ["", "### State machine", "", "| Transition | From | Event | When | Commands | To | Note |", "|---|---|---|---|---|---|---|"]
        for t in s["transitions"]:
            evs = ("all of " + ", ".join(t["all_of"])) if "all_of" in t else t["event"]
            L.append(f"| {t['id']} | {', '.join(lst(t['from']))} | {evs} | {md_cell(t.get('guard', ''))} | {', '.join(t['do'])} | {t['to']} | {md_cell(t.get('note', ''))} |")
        n += 1
        open(f"diagrams/sequence/saga-{n:02d}-{sid}-state-machine.md", "w").write(f"# {sid}: state machine\n\nGenerated from configs/events/sagas.yaml.\n\n```mermaid\n{state_diagram(s)}\n```\n")
        L += ["", f"Diagram: diagrams/sequence/saga-{n:02d}-{sid}-state-machine.md"]
    L += ["", "### Scenarios", ""]
    for sc in s["scenarios"]:
        body = seq_hybrid(s, sc) if s["style"] == "hybrid" else seq_orchestrated(s, sc)
        fname = f"diagrams/sequence/saga-{sid}-{sc['id']}.md"
        open(fname, "w").write(f"# {sid}: {sc['name']}\n\nGenerated from configs/events/sagas.yaml.\n\n```mermaid\n{body}\n```\n")
        path = (" (" + " > ".join(sc["path"]) + ")") if "path" in sc else ""
        L.append(f"- {sc['name']}{path}: {fname}")
    L += ["", "### Failure modes", "", "| Scenario | Detection | Handling | Result |", "|---|---|---|---|"]
    for fm in s["failure_modes"]:
        L.append(f"| {md_cell(fm['scenario'])} | {md_cell(fm['detection'])} | {md_cell(fm['handling'])} | {md_cell(fm['result'])} |")
open("docs/04-events/sagas.md", "w").write("\n".join(L) + "\n")
print("wrote docs/04-events/sagas.md and", len(os.listdir("diagrams/sequence")), "diagrams in diagrams/sequence/")