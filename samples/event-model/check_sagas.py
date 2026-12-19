"""Check the saga definitions against the event model and the gRPC policies (Day 6).

  1. hybrid saga: sync steps name a real RPC and the command that produces their success events; async steps
     are real policies triggered by events the sync steps produce; parallel groups share one caller,
  2. orchestrated sagas: step commands, compensations and success/failure events exist, belong to the saga's
     aggregate and carry its saga marker; every saga-triggered command is used; compensation is wired into
     the transitions (and only after its dependency event when given); at most one pivot and nothing
     compensatable after it,
  3. state machines: all states reachable, terminal states have no exits, non-terminal states have exits,
     transitions with the same state and event are distinguished by guards, triggering events carry the saga marker,
  4. scenarios are valid paths from the start to a terminal state; the abort scenario compensates in reverse
     step order; external steps have a timeout and retry, and their worst-case duration stays within 300 s.

Usage: python samples/event-model/check_sagas.py configs/events/event-model.yaml configs/events/sagas.yaml configs/grpc/service-policies.yaml
Needs: pip install pyyaml. Exit code 1 on any failure.
"""
import sys
import yaml

MAX_STEP_SECONDS = 300  # ASSUMED upper bound for one step including retries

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

model = yaml.safe_load(open(sys.argv[1]))
doc = yaml.safe_load(open(sys.argv[2]))
rpcs = load_rpc_policies(sys.argv[3])
events = {e["name"]: e for e in model["events"]}
cmds = {c["name"]: c for c in model["commands"]}
aggs = model["aggregates"]
policies = {p["id"]: p for p in model["policies"]}
errors = []
targets = doc["command_targets"]
sources = doc["event_sources"]

def sagas_of(e):
    v = e.get("saga")
    return [] if v is None else ([v] if isinstance(v, str) else list(v))

def cmd_sagas(c):
    v = c.get("trigger", {}).get("saga")
    return [] if v is None else ([v] if isinstance(v, str) else list(v))

def as_list(x):
    return x if isinstance(x, list) else [x]

by_id = {}
for s in doc["sagas"]:
    if s["id"] in by_id:
        errors.append(f"duplicate saga {s['id']}")
    by_id[s["id"]] = s
    if s["style"] not in ("hybrid", "orchestrated"):
        errors.append(f"{s['id']}: unknown style {s['style']}")
for a in aggs:
    if a.endswith("Saga") and a not in by_id:
        errors.append(f"saga aggregate {a} has no definition")

for s in doc["sagas"]:
    sid = s["id"]
    steps = {}
    for st in s["steps"]:
        if st["id"] in steps:
            errors.append(f"{sid}: duplicate step {st['id']}")
        steps[st["id"]] = st
        for ev in st.get("success", []) + st.get("failure", []) + st.get("escalation", []):
            if ev not in events:
                errors.append(f"{sid} {st['id']}: unknown event {ev}")
        if st.get("compensation") in ("none", None) and not st.get("reason"):
            errors.append(f"{sid} {st['id']}: compensation none needs a reason")

    # ---------------- hybrid ----------------
    if s["style"] == "hybrid":
        sync_events = set()
        for st in s["steps"]:
            if st["mode"] == "sync":
                if st["command"] not in cmds:
                    errors.append(f"{sid} {st['id']}: unknown command {st['command']}")
                if "rpc" in st and norm_rpc(st["rpc"]) not in rpcs:
                    errors.append(f"{sid} {st['id']}: rpc {st['rpc']} is not in service-policies.yaml")
                for ev in st["success"]:
                    if ev in events and events[ev]["command"] != st["command"]:
                        errors.append(f"{sid} {st['id']}: {ev} is produced by {events[ev]['command']}, not {st['command']}")
                sync_events |= set(st["success"])
            elif policies.get(st.get("policy")) is None:
                errors.append(f"{sid} {st['id']}: unknown policy {st.get('policy')}")
        for st in s["steps"]:
            if st["mode"] == "async":
                p = policies.get(st.get("policy"))
                if p and not set(p["when"]) <= sync_events:
                    errors.append(f"{sid} {st['id']}: policy {p['id']} is triggered by {p['when']}, which no synchronous step produces")
        for grp in s.get("parallel_groups", []):
            if len({steps[i]["caller"] for i in grp}) != 1:
                errors.append(f"{sid}: parallel group {grp} has several callers")
        for sc in s.get("scenarios", []):
            for f in sc["failed"]:
                if f not in steps:
                    errors.append(f"{sid} scenario {sc['id']}: unknown step {f}")
        continue

    # ---------------- orchestrated ----------------
    agg = s["aggregate"]
    if aggs.get(agg) != s["owner"]:
        errors.append(f"{sid}: aggregate {agg} belongs to {aggs.get(agg)}, not {s['owner']}")
    start = s["start"]
    if "policy" in start:
        p = policies.get(start["policy"])
        if p is None or cmds.get(p["then"], {}).get("aggregate") != agg:
            errors.append(f"{sid}: start policy {start['policy']} must trigger a command of {agg}")
    elif "via" in start:
        parent = by_id.get(start["via"])
        if parent is None or not any(cmds.get(st.get("command"), {}).get("aggregate") == agg for st in parent["steps"]):
            errors.append(f"{sid}: parent saga {start['via']} has no step that starts it")
    step_cmds, comp_cmds, referenced = set(), set(), set()
    if sum(1 for st in s["steps"] if st["kind"] == "pivot") > 1:
        errors.append(f"{sid}: more than one pivot step")
    seen_pivot = False
    for st in s["steps"]:
        c = cmds.get(st["command"])
        if c is None:
            errors.append(f"{sid} {st['id']}: unknown command {st['command']}")
            continue
        step_cmds.add(st["command"])
        if st["kind"] not in ("compensatable", "pivot", "retriable", "wait"):
            errors.append(f"{sid} {st['id']}: unknown kind {st['kind']}")
        if "via_rpc" in st:
            r = rpcs.get(norm_rpc(st["via_rpc"]))
            callers = (r or {}).get("callers") or (r or {}).get("allowed_callers")
            if r is None:
                errors.append(f"{sid} {st['id']}: {st['via_rpc']} is not in service-policies.yaml")
            elif callers is not None and s["owner"] not in callers:
                errors.append(f"{sid} {st['id']}: {s['owner']} is not a caller of {st['via_rpc']} in service-policies.yaml")
        elif aggs.get(c["aggregate"]) != s["owner"] and st["kind"] != "wait":
            errors.append(f"{sid} {st['id']}: command {st['command']} belongs to {aggs.get(c['aggregate'])}; use via_rpc for a cross-service step")
        if st["kind"] != "wait" and sid not in cmd_sagas(c) and not (st["kind"] == "retriable" and cmds[st["command"]]["aggregate"] == agg):
            errors.append(f"{sid} {st['id']}: command {st['command']} does not list {sid} as a trigger in the event model")
        for ev in st["success"] + st["failure"]:
            e = events.get(ev)
            if e is None:
                continue
            referenced.add(ev)
            if e["aggregate"] != c["aggregate"]:
                errors.append(f"{sid} {st['id']}: event {ev} belongs to {e['aggregate']}, not {c['aggregate']}")
            if sid not in sagas_of(e):
                errors.append(f"{sid} {st['id']}: event {ev} needs saga marker {sid} in the event model")
        for ev in st.get("escalation", []):
            referenced.add(ev)
            if sid not in sagas_of(events.get(ev, {})):
                errors.append(f"{sid} {st['id']}: event {ev} needs saga marker {sid}")
        for ev in st.get("emits", []):
            referenced.add(ev)
            if ev not in events:
                errors.append(f"{sid} {st['id']}: unknown event {ev}")
            elif events[ev]["command"] != st["command"]:
                errors.append(f"{sid} {st['id']}: {ev} is produced by {events[ev]['command']}, not {st['command']}")
        comp = st.get("compensation")
        if st["kind"] == "compensatable":
            if not isinstance(comp, dict):
                errors.append(f"{sid} {st['id']}: compensatable step needs a compensation")
            else:
                if comp["command"] not in cmds:
                    errors.append(f"{sid} {st['id']}: unknown compensation command {comp['command']}")
                elif sid not in cmd_sagas(cmds[comp["command"]]):
                    errors.append(f"{sid} {st['id']}: compensation {comp['command']} does not list {sid} as a trigger")
                for ev in comp["events"]:
                    if ev not in events:
                        errors.append(f"{sid} {st['id']}: unknown compensation event {ev}")
                    else:
                        referenced.add(ev)
                if "after" in comp and comp["after"] not in events:
                    errors.append(f"{sid} {st['id']}: unknown event {comp['after']}")
                comp_cmds.add(comp["command"])
        elif comp != "none":
            errors.append(f"{sid} {st['id']}: {st['kind']} steps must have compensation: none")
        if seen_pivot and st["kind"] == "compensatable":
            errors.append(f"{sid} {st['id']}: compensatable step after the pivot")
        if st["kind"] == "pivot":
            seen_pivot = True
        if targets.get(st["command"]) in ("CardSystem", "Chargeback"):
            r, t = st.get("retry"), st.get("timeout_s")
            if not r or not t:
                errors.append(f"{sid} {st['id']}: external step needs retry and timeout_s")
            else:
                backoff, b = 0.0, r["initial_backoff_ms"] / 1000
                for _ in range(r["max_attempts"] - 1):
                    backoff += min(b, r.get("max_backoff_ms", 10**9) / 1000)
                    b *= r.get("multiplier", 1)
                worst = r["max_attempts"] * t + backoff
                print(f"  {sid} {st['id']}: worst case {worst:.1f} s ({r['max_attempts']} attempts x {t} s plus backoff)")
                if worst > MAX_STEP_SECONDS:
                    errors.append(f"{sid} {st['id']}: worst case {worst:.1f} s exceeds {MAX_STEP_SECONDS} s")

    # states and transitions
    states = set(s["states"]) | {"START"}
    terminal = set(s["terminal_states"])
    trans = {t["id"]: t for t in s["transitions"]}
    adj, group = {}, {}
    used_cmds, on_events = set(), set()
    for t in s["transitions"]:
        frm = as_list(t["from"])
        for f in frm:
            if f not in states:
                errors.append(f"{sid} {t['id']}: unknown state {f}")
            adj.setdefault(f, set()).add(t["to"])
        if t["to"] not in states:
            errors.append(f"{sid} {t['id']}: unknown state {t['to']}")
        evs = ([t["event"]] if "event" in t else []) + t.get("all_of", [])
        if not evs:
            errors.append(f"{sid} {t['id']}: no trigger")
        for ev in evs:
            if ev == "timeout":
                continue
            if ev not in events:
                errors.append(f"{sid} {t['id']}: unknown event {ev}")
            else:
                on_events.add(ev)
                if "START" not in frm and sid not in sagas_of(events[ev]):
                    errors.append(f"{sid} {t['id']}: event {ev} needs saga marker {sid}")
            if ev not in sources:
                errors.append(f"{sid} {t['id']}: event {ev} has no diagram source")
        if "START" in frm and "policy" in start and evs != policies[start["policy"]]["when"]:
            errors.append(f"{sid} {t['id']}: start event {evs} differs from policy {start['policy']} trigger")
        for c in t["do"]:
            if c not in cmds:
                errors.append(f"{sid} {t['id']}: unknown command {c}")
            elif c not in step_cmds | comp_cmds and cmds[c].get("aggregate") != agg:
                errors.append(f"{sid} {t['id']}: command {c} is neither a step, a compensation nor a lifecycle command of {agg}")
            if c not in targets:
                errors.append(f"{sid} {t['id']}: command {c} has no diagram target")
            used_cmds.add(c)
        for ev in evs:
            for f in frm:
                group.setdefault((f, ev), []).append(t)
    for (f, ev), ts in group.items():
        if len(ts) > 1 and any(not t.get("guard") for t in ts):
            errors.append(f"{sid}: several transitions from {f} on {ev} need guards")
    reach, todo = set(), ["START"]
    while todo:
        x = todo.pop()
        if x in reach:
            continue
        reach.add(x)
        todo += list(adj.get(x, []))
    for st_ in s["states"]:
        if st_ not in reach:
            errors.append(f"{sid}: state {st_} is not reachable")
        if st_ in terminal and adj.get(st_):
            errors.append(f"{sid}: terminal state {st_} has outgoing transitions")
        if st_ not in terminal and not adj.get(st_):
            errors.append(f"{sid}: non-terminal state {st_} has no outgoing transition")
    if not terminal <= set(s["states"]):
        errors.append(f"{sid}: terminal states must be states")
    for c in cmds.values():
        if sid in cmd_sagas(c) and c["name"] not in used_cmds:
            errors.append(f"{sid}: command {c['name']} is triggered by this saga but no transition issues it")
    for st in s["steps"]:
        comp = st.get("compensation")
        if isinstance(comp, dict):
            issuing = [t for t in s["transitions"] if comp["command"] in t["do"]]
            if not issuing:
                errors.append(f"{sid} {st['id']}: compensation {comp['command']} is not issued by any transition")
            if "after" in comp:
                trig = [t for t in s["transitions"] if comp["after"] == t.get("event")]
                if not trig:
                    errors.append(f"{sid} {st['id']}: no transition is triggered by {comp['after']}")
                for t in trig:
                    if comp["command"] not in t["do"]:
                        errors.append(f"{sid} {st['id']}: transition {t['id']} on {comp['after']} must issue the compensation {comp['command']}")
    for sc in s["scenarios"]:
        path = [trans.get(i) for i in sc["path"]]
        if None in path:
            errors.append(f"{sid} scenario {sc['id']}: unknown transition in path")
            continue
        if "START" not in as_list(path[0]["from"]):
            errors.append(f"{sid} scenario {sc['id']}: must begin at START")
        for a, b in zip(path, path[1:]):
            if a["to"] not in as_list(b["from"]):
                errors.append(f"{sid} scenario {sc['id']}: {a['id']} ends in {a['to']} but {b['id']} starts from {b['from']}")
        if path[-1]["to"] not in terminal:
            errors.append(f"{sid} scenario {sc['id']}: ends in {path[-1]['to']}, not a terminal state")
        if sc["id"].startswith("abort"):
            order = [c for t in path for c in t["do"] if c in comp_cmds]
            plain = [st for st in s["steps"] if isinstance(st.get("compensation"), dict) and "after" not in st["compensation"]]
            idx = {st["id"]: i for i, st in enumerate(s["steps"])}
            limit = idx[next(st["id"] for st in s["steps"] if st["kind"] == "wait")]
            want = [st["compensation"]["command"] for st in reversed(plain) if idx[st["id"]] < limit]
            got = [c for c in order if c in want]
            if got != want:
                errors.append(f"{sid} scenario {sc['id']}: compensations run {got}, reverse step order is {want}")
            for st in s["steps"]:
                comp = st.get("compensation")
                if isinstance(comp, dict) and idx[st["id"]] < limit and comp["command"] not in order:
                    errors.append(f"{sid} scenario {sc['id']}: compensation {comp['command']} never runs")
    for ev, e in events.items():
        if sid in sagas_of(e) and ev not in referenced | on_events:
            errors.append(f"{sid}: event {ev} has the saga marker but the saga never uses it")

print(f"sagas: {len(doc['sagas'])}; steps: {sum(len(s['steps']) for s in doc['sagas'])}; "
      f"transitions: {sum(len(s.get('transitions', [])) for s in doc['sagas'])}; scenarios: {sum(len(s.get('scenarios', [])) for s in doc['sagas'])}")
if errors:
    print("FAILED:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("All saga checks passed.")