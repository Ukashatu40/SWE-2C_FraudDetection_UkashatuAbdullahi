"""Check the CQRS read models and the consistency register (Day 6).

  1. the read models match the six in the event model: same ids, owners, and the same events (sources, local events,
     ingested events and internal events together equal fed_by); every event is read from the topic the model says it is
     published on, and the owner consumes that topic in topics.yaml,
  2. topologies are valid graphs: known ops, inputs exist, no cycles, every node leads to a sink, windows, joins and
     punctuators have their settings, tables and sinks use known stores and unique table names,
  3. every output has an emit mode consistent with its topology, a declared maximum staleness that is at least the
     derived lower bound and within the bound of its freshness class, and each model has an output in the class that the
     event model gives as its refresh,
  4. raw ingest tables keep scores for label maturity plus a margin and labels for at least a year; storage is estimated,
  5. the consistency register entries are complete, and label lag equals the label maturity.

Usage: python samples/event-model/check_read_models.py configs/events/event-model.yaml configs/kafka/topics.yaml configs/events/read-models.yaml
Needs: pip install pyyaml. Exit code 1 on any failure.
"""
import os
import sys
import yaml

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from read_model_lib import derive_staleness, human  # noqa: E402

model = yaml.safe_load(open(sys.argv[1]))
topics = {t["name"]: t for t in yaml.safe_load(open(sys.argv[2]))["topics"]}
doc = yaml.safe_load(open(sys.argv[3]))
events = {e["name"]: e for e in model["events"]}
aggs = model["aggregates"]
model_rms = {r["id"]: r for r in model["read_models"]}
engine, classes, stores = doc["engine"], doc["refresh_classes"], doc["stores"]
errors, notes = [], []

def err(msg):
    errors.append(msg)

def topic_retention_days(t):
    if "retention_days" in t:
        return float(t["retention_days"])
    ms = t.get("retention_ms")
    return ms / 86400000 if isinstance(ms, (int, float)) and ms > 0 else None

def consumers(t):
    return {c["service"] if isinstance(c, dict) else c for c in topics[t].get("consumers", [])}

# ---- engine ----
for k in ("commit_interval_ms", "sink_flush_ms", "topic_retention_days", "label_maturity_days", "tx_per_day"):
    if not isinstance(engine.get(k), (int, float)) or engine[k] <= 0:
        err(f"engine.{k} must be a positive number")
if engine["processing_guarantee"] != "exactly_once_v2":
    err("engine.processing_guarantee must be exactly_once_v2")
for v in model_rms.values():
    if v["refresh"] not in doc["refresh_map"]:
        err(f"refresh '{v['refresh']}' of {v['id']} is not in refresh_map")
for c in doc["refresh_map"].values():
    if c not in classes:
        err(f"refresh_map points to unknown class {c}")

# ---- ingest ----
tables, ingest = set(), {}
total_gb = 0.0
for ing in doc["ingest"]:
    ingest[ing["id"]] = ing
    if ing["topic"] not in topics:
        err(f"{ing['id']}: unknown topic {ing['topic']}")
        continue
    if ing["store"] not in stores:
        err(f"{ing['id']}: unknown store {ing['store']}")
    if ing["table"] in tables:
        err(f"{ing['id']}: table {ing['table']} is used twice")
    tables.add(ing["table"])
    if engine["host_service"] not in consumers(ing["topic"]):
        err(f"{ing['id']}: {engine['host_service']} does not consume {ing['topic']} in topics.yaml")
    for ev in ing["events"]:
        if ev not in events:
            err(f"{ing['id']}: unknown event {ev}")
        elif events[ev].get("kafka") != ing["topic"]:
            err(f"{ing['id']}: {ev} is published on {events[ev].get('kafka')}, not {ing['topic']}")
    if {"ml_scored", "challenger_scored"} & set(ing["events"]) and ing["retention_days"] < engine["label_maturity_days"] + 30:
        err(f"{ing['id']}: scores must be kept at least {engine['label_maturity_days'] + 30} days (label maturity plus 30)")
    if "chargeback_outcome_received" in ing["events"] and ing["retention_days"] < 365:
        err(f"{ing['id']}: labels must be kept at least 365 days")
    rows = ing.get("rows_per_day") or ing.get("rows_per_tx", 0) * engine["tx_per_day"]
    gb = rows * ing["retention_days"] * ing["bytes_per_row"] / ing["compression"] / 1e9
    total_gb += gb
    notes.append(f"  {ing['id']}: {rows / 1e6:.1f} M rows/day x {ing['retention_days']} days = {gb:.0f} GB compressed (ASSUMED sizes)")

# ---- read models ----
if set(r["id"] for r in doc["read_models"]) != set(model_rms):
    err(f"read model ids differ: yaml {sorted(r['id'] for r in doc['read_models'])}, event model {sorted(model_rms)}")
OPS = {"source", "local", "filter", "rekey", "map", "flatmap", "join", "window", "table", "aggregate", "punctuate", "batch", "sink"}
EMITS = {"on_update", "on_window_close", "periodic", "batch", "local_commit"}
rows_out = []
n_nodes = n_outputs = 0
for rm in doc["read_models"]:
    rid = rm["id"]
    m = model_rms.get(rid)
    if m is None:
        continue
    if rm["owner"] != m["owner"]:
        err(f"{rid}: owner {rm['owner']} differs from the event model ({m['owner']})")
    if rm["kind"] not in ("stream", "batch", "stream_and_batch", "in_service_projection"):
        err(f"{rid}: unknown kind {rm['kind']}")
    nodes = {}
    covered = set(rm.get("internal_events", []))
    for ev in rm.get("internal_events", []):
        if ev not in events:
            err(f"{rid}: unknown internal event {ev}")
        elif aggs.get(events[ev]["aggregate"]) != rm["owner"]:
            err(f"{rid}: internal event {ev} belongs to {aggs.get(events[ev]['aggregate'])}, not {rm['owner']}")
    for n in rm["nodes"]:
        n_nodes += 1
        if n["id"] in nodes:
            err(f"{rid}: duplicate node {n['id']}")
        nodes[n["id"]] = n
        if n["op"] not in OPS:
            err(f"{rid} {n['id']}: unknown op {n['op']}")
    for n in rm["nodes"]:
        nid, op = n["id"], n["op"]
        for i in n.get("inputs", []):
            if i not in nodes:
                err(f"{rid} {nid}: unknown input {i}")
        if op in ("source", "local", "batch") and n.get("inputs"):
            err(f"{rid} {nid}: {op} nodes take no inputs")
        if op not in ("source", "local", "batch") and not n.get("inputs"):
            err(f"{rid} {nid}: {op} needs inputs")
        if op == "source":
            t = n["topic"]
            if t not in topics:
                err(f"{rid} {nid}: unknown topic {t}")
                continue
            if rm["owner"] not in consumers(t):
                err(f"{rid} {nid}: {rm['owner']} does not consume {t} in topics.yaml")
            for ev in n["events"]:
                covered.add(ev)
                if ev not in events:
                    err(f"{rid} {nid}: unknown event {ev}")
                elif events[ev].get("kafka") != t:
                    err(f"{rid} {nid}: {ev} is published on {events[ev].get('kafka')}, not {t}")
            r = topic_retention_days(topics[t])
            if r is not None and r < engine["topic_retention_days"]:
                err(f"{rid} {nid}: topic {t} retains {r} days, less than the {engine['topic_retention_days']} the replay story assumes")
            if "expect_key" in n:
                k = topics[t].get("key") or topics[t].get("partition_key")
                if k is not None and str(k) != n["expect_key"]:
                    notes.append(f"  NOTE {rid} {nid}: topic {t} is keyed by {k} in topics.yaml, the topology expects {n['expect_key']}")
                elif k is None:
                    notes.append(f"  NOTE {rid} {nid}: topics.yaml gives no key for {t}; confirm it is {n['expect_key']}")
        if op == "local":
            for ev in n["events"]:
                covered.add(ev)
                if ev not in events:
                    err(f"{rid} {nid}: unknown event {ev}")
                elif aggs.get(events[ev]["aggregate"]) != rm["owner"]:
                    err(f"{rid} {nid}: local event {ev} belongs to {aggs.get(events[ev]['aggregate'])}, not {rm['owner']}")
        if op == "batch":
            if not n.get("schedule"):
                err(f"{rid} {nid}: batch needs a schedule")
            for r_ in n["reads"]:
                if r_ not in ingest:
                    err(f"{rid} {nid}: unknown ingest {r_}")
                else:
                    covered |= set(ingest[r_]["events"])
        if op == "window":
            w = n.get("window", {})
            if w.get("type") != "tumbling" or w.get("size_s", 0) <= 0 or w.get("grace_s", -1) < 0:
                err(f"{rid} {nid}: window needs type tumbling, size_s > 0 and grace_s >= 0")
        if op == "join":
            j = n.get("join", {})
            if len(n.get("inputs", [])) != 2 or j.get("within_s", 0) <= 0 or j.get("grace_s", -1) < 0:
                err(f"{rid} {nid}: join needs two inputs, within_s > 0 and grace_s >= 0")
        if op == "punctuate" and n.get("period_s", 0) <= 0:
            err(f"{rid} {nid}: punctuate needs period_s")
        if op == "sink":
            if n.get("store") not in stores:
                err(f"{rid} {nid}: unknown store {n.get('store')}")
            if n.get("table") in tables:
                err(f"{rid} {nid}: table {n.get('table')} is used twice")
            tables.add(n.get("table"))
    if covered != set(m["fed_by"]):
        missing, extra = sorted(set(m["fed_by"]) - covered), sorted(covered - set(m["fed_by"]))
        err(f"{rid}: events differ from the event model: not covered {missing}, not in event model {extra}")
    # graph: acyclic, everything leads to a sink
    color = {}
    def visit(x):
        if color.get(x) == 1:
            err(f"{rid}: cycle through {x}")
            return
        if color.get(x) == 2:
            return
        color[x] = 1
        for y in [k for k, v in nodes.items() if x in v.get("inputs", [])]:
            visit(y)
        color[x] = 2
    for x in nodes:
        visit(x)
    def leads_to_sink(x, seen=()):
        if nodes[x]["op"] == "sink":
            return True
        return any(leads_to_sink(y, seen + (x,)) for y in [k for k, v in nodes.items() if x in v.get("inputs", [])] if y not in seen)
    for x, n in nodes.items():
        if n["op"] != "sink" and not leads_to_sink(x):
            err(f"{rid} {x}: does not lead to a sink")
    # kind against topology
    ops = {n["op"] for n in nodes.values()}
    if rm["kind"] == "stream" and "batch" in ops:
        err(f"{rid}: a stream model has a batch node")
    if rm["kind"] == "batch" and ops & {"window", "aggregate", "table", "join", "punctuate"}:
        err(f"{rid}: a batch model has streaming nodes")
    if rm["kind"] == "stream_and_batch" and not ("batch" in ops and "window" in ops):
        err(f"{rid}: stream_and_batch needs a window and a batch node")
    if rm["kind"] == "in_service_projection" and ("local" not in ops or rm["owner"] == engine["host_service"]):
        err(f"{rid}: a projection needs local events and lives outside {engine['host_service']}")
    # outputs
    wanted = doc["refresh_map"].get(m["refresh"])
    if wanted and wanted not in [o["class"] for o in rm["outputs"]]:
        err(f"{rid}: no output in class {wanted}, which the event model gives as refresh '{m['refresh']}'")
    def upstream(x):
        out, stack = set(), [x]
        while stack:
            y = stack.pop()
            if y in out:
                continue
            out.add(y)
            stack += nodes[y].get("inputs", [])
        return out
    for o in rm["outputs"]:
        n_outputs += 1
        if o["node"] not in nodes or nodes[o["node"]]["op"] != "sink":
            err(f"{rid} output '{o['name']}': node {o['node']} is not a sink")
            continue
        if o["emit"] not in EMITS:
            err(f"{rid} output '{o['name']}': unknown emit {o['emit']}")
            continue
        up_ids = upstream(o["node"])
        up = {nodes[y]["op"] for y in up_ids}
        if o["emit"] == "batch" and ("batch" not in up or not o.get("period_s") or not o.get("runtime_s")):
            err(f"{rid} output '{o['name']}': batch output needs a batch node upstream, period_s and runtime_s")
        if o["emit"] == "on_window_close" and "window" not in up:
            err(f"{rid} output '{o['name']}': on_window_close needs a window upstream")
        if o["emit"] == "periodic" and o.get("period_s") not in [nodes[y]["period_s"] for y in up_ids if nodes[y]["op"] == "punctuate"]:
            err(f"{rid} output '{o['name']}': periodic output needs a punctuate node with the same period_s upstream")
        if o["emit"] in ("on_update", "on_window_close", "periodic") and "batch" in up:
            err(f"{rid} output '{o['name']}': a streaming output has a batch node upstream")
        if o["class"] not in classes:
            err(f"{rid} output '{o['name']}': unknown class {o['class']}")
            continue
        if any(k not in o for k in {"batch": ("period_s", "runtime_s"), "periodic": ("period_s",)}.get(o["emit"], ())):
            continue
        d = derive_staleness(rm, o, engine)
        rows_out.append((rid, o["name"], o["class"], d, o["max_staleness_s"], classes[o["class"]]))
        if o["max_staleness_s"] < d:
            err(f"{rid} output '{o['name']}': declared {o['max_staleness_s']} s is below the derived {d:g} s")
        if o["max_staleness_s"] > classes[o["class"]]:
            err(f"{rid} output '{o['name']}': declared {o['max_staleness_s']} s exceeds the {o['class']} bound of {classes[o['class']]} s")

# ---- register ----
ids = set()
for r in doc["register"]:
    if r["id"] in ids:
        err(f"register: duplicate {r['id']}")
    ids.add(r["id"])
    for k in ("area", "source", "derived", "mechanism", "class", "max_staleness_s", "basis", "metric", "effect", "mitigation"):
        if not r.get(k):
            err(f"register {r['id']}: missing {k}")
    if not str(r.get("basis", "")).split(" ")[0].rstrip(",") in ("PDF", "TARGET", "ASSUMED"):
        err(f"register {r['id']}: basis must start with PDF, TARGET or ASSUMED")
    if r.get("class") == "label_lag":
        if r["max_staleness_s"] != engine["label_maturity_days"] * 86400:
            err(f"register {r['id']}: label lag must equal label_maturity_days ({engine['label_maturity_days'] * 86400} s)")
    elif r.get("class") in classes:
        if r["max_staleness_s"] > classes[r["class"]]:
            err(f"register {r['id']}: {r['max_staleness_s']} s exceeds the {r['class']} bound")
    else:
        err(f"register {r['id']}: unknown class {r.get('class')}")

print(f"read models: {len(doc['read_models'])}; nodes: {n_nodes}; outputs: {n_outputs}; ingest tables: {len(doc['ingest'])}; register entries: {len(doc['register'])}")
for rid, name, cl, d, declared, bound in rows_out:
    print(f"  {rid} {name}: derived {human(d)}, declared {human(declared)}, {cl} bound {human(bound)}")
for n in notes:
    print(n)
print(f"  raw ingest storage: about {total_gb:.0f} GB compressed (ASSUMED sizes)")
if errors:
    print("FAILED:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("All read model checks passed.")