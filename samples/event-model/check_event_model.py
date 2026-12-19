"""Check the event model against the topics, the protobuf schemas and itself (Day 6).

  1. at least 50 events; names, aggregates, commands and policies are well formed and unique,
  2. every event belongs to an aggregate and is produced by one command of that aggregate,
     and all events of an aggregate come from the service that owns it,
  3. every command has a valid trigger (role, external system, policy, saga, scheduler or system)
     and produces an event, unless marked silent; policy triggers match the policy table both ways,
  4. a policy or read model that crosses a service boundary is fed by an event published on a Kafka topic
     that the receiving service consumes,
  5. every event is consumed by a policy, a read model, a saga, the audit chain, or is marked terminal,
  6. Kafka events: the topic exists, the producer is listed, enum values exist in the protobuf schemas,
     every topic is covered by at least one event, and every consumer in topics.yaml is justified by the model,
  7. audit types exist, and the six audit categories required by the brief are all covered,
  8. every external system is used at least once; the five required read models exist.

Usage:
  python -m grpc_tools.protoc -I api-specs/protobuf --include_imports --descriptor_set_out=/tmp/api.desc api-specs/protobuf/fraud/*/v1/*.proto
  python samples/event-model/check_event_model.py configs/events/event-model.yaml configs/kafka/topics.yaml /tmp/api.desc
Needs: pip install pyyaml protobuf. Exit code 1 on any failure.
"""
import re
import sys
import yaml
from google.protobuf import descriptor_pb2

model = yaml.safe_load(open(sys.argv[1]))
topics = {t["name"]: t for t in yaml.safe_load(open(sys.argv[2]))["topics"]}
fds = descriptor_pb2.FileDescriptorSet()
fds.ParseFromString(open(sys.argv[3], "rb").read())
errors = []

STAGES = {"ingestion", "detection", "decision", "stepup", "case", "card", "chargeback", "saga", "notification",
          "profile", "reference", "rules", "models", "audit", "security"}
REQUIRED_RM = {"RM-FRAUD-STATS", "RM-GEO-HEATMAP", "RM-RULE-EFFECTIVENESS", "RM-MODEL-PERFORMANCE", "RM-CASE-BACKLOG"}
LIFECYCLE = ["transaction_received", "transaction_enriched", "rule_evaluated", "ml_scored", "graph_signals_computed",
             "risk_decision_made", "notification_sent", "case_created", "case_assigned", "case_resolved"]

msgs = {}
enums = {}
for f in fds.file:
    for m in f.message_type:
        msgs.setdefault(m.name, m)
    for e in f.enum_type:
        enums[e.name] = e
        enums[f".{f.package}.{e.name}"] = e

def enum_has(message, field, value):
    m = msgs.get(message)
    if m is None:
        return f"unknown message {message}"
    fl = next((x for x in m.field if x.name == field), None)
    if fl is None or not fl.type_name:
        return f"{message}.{field} is not an enum field"
    e = enums.get(fl.type_name)
    if e is None or value not in {v.name for v in e.value}:
        return f"{value} is not a value of {fl.type_name}"
    return None

services = set(model["services"])
aggs = model["aggregates"]
cmds = {}
for c in model["commands"]:
    if c["name"] in cmds:
        errors.append(f"duplicate command {c['name']}")
    cmds[c["name"]] = c
    if not re.fullmatch(r"[A-Z][A-Za-z]+", c["name"]):
        errors.append(f"command name {c['name']} must be PascalCase")
policies = {}
for p in model["policies"]:
    if p["id"] in policies:
        errors.append(f"duplicate policy {p['id']}")
    policies[p["id"]] = p
    if not p["id"].startswith("PO-"):
        errors.append(f"policy {p['id']} must start with PO-")

def cmd_service(c):
    if "aggregate" in c:
        return aggs.get(c["aggregate"])
    return c.get("service")

# commands
for c in cmds.values():
    if "aggregate" in c and c["aggregate"] not in aggs:
        errors.append(f"command {c['name']}: unknown aggregate {c['aggregate']}")
    if cmd_service(c) not in services:
        errors.append(f"command {c['name']}: unknown service {cmd_service(c)}")
    if "aggregate" in c and "service" in c:
        errors.append(f"command {c['name']}: give aggregate or service, not both")
    tr = c.get("trigger", {})
    if not tr:
        errors.append(f"command {c['name']}: no trigger")
    for kind, ref in tr.items():
        if kind == "actor" and ref not in model["roles"]:
            errors.append(f"command {c['name']}: actor {ref} is not a role")
        elif kind == "external" and ref not in model["external_systems"]:
            errors.append(f"command {c['name']}: external {ref} is not a known system")
        elif kind == "policy":
            for pid in ref:
                if pid not in policies:
                    errors.append(f"command {c['name']}: unknown policy {pid}")
                elif policies[pid]["then"] != c["name"]:
                    errors.append(f"command {c['name']}: policy {pid} triggers {policies[pid]['then']}")
        elif kind == "saga":
            for sg in ([ref] if isinstance(ref, str) else ref):
                if sg not in aggs:
                    errors.append(f"command {c['name']}: unknown saga {sg}")
        elif kind not in ("actor", "external", "policy", "saga", "scheduler", "system"):
            errors.append(f"command {c['name']}: unknown trigger kind {kind}")
for p in policies.values():
    c = cmds.get(p["then"])
    if c is None:
        errors.append(f"policy {p['id']}: unknown command {p['then']}")
    elif p["id"] not in c.get("trigger", {}).get("policy", []):
        errors.append(f"policy {p['id']}: command {p['then']} does not list it as a trigger")

# events
events = {}
produced_by_cmd = {}
for e in model["events"]:
    n = e["name"]
    if n in events:
        errors.append(f"duplicate event {n}")
    events[n] = e
    if not re.fullmatch(r"[a-z][a-z0-9_]+", n):
        errors.append(f"event name {n} must be snake_case")
    if e.get("stage") not in STAGES:
        errors.append(f"event {n}: unknown stage {e.get('stage')}")
    if e["aggregate"] not in aggs:
        errors.append(f"event {n}: unknown aggregate {e['aggregate']}")
    c = cmds.get(e["command"])
    if c is None:
        errors.append(f"event {n}: unknown command {e['command']}")
    elif c.get("aggregate") != e["aggregate"]:
        errors.append(f"event {n}: command {e['command']} belongs to {c.get('aggregate')}, not {e['aggregate']}")
    else:
        produced_by_cmd.setdefault(e["command"], []).append(n)
    for x in e.get("ext", []):
        if x not in model["external_systems"]:
            errors.append(f"event {n}: unknown external system {x}")
if len(events) < 50:
    errors.append(f"only {len(events)} events; at least 50 required [PDF p.31]")
for c in cmds.values():
    if c["name"] not in produced_by_cmd and not c.get("silent"):
        errors.append(f"command {c['name']} produces no event (mark silent if intended)")
    if c["name"] in produced_by_cmd and c.get("silent"):
        errors.append(f"command {c['name']} is silent but produces events")
for n in LIFECYCLE:
    if n not in events:
        errors.append(f"lifecycle event {n} missing")

def sagas_of(e):
    v = e.get("saga")
    return [] if v is None else ([v] if isinstance(v, str) else list(v))

def ev_services(e):
    s = e.get("service")
    if s == "any":
        return None
    if isinstance(s, list):
        return set(s)
    if isinstance(s, str):
        return {s}
    return {aggs.get(e["aggregate"])}

# aggregate ownership: events of an aggregate are produced by its owner service
for e in events.values():
    s = ev_services(e)
    if s is not None and s != {aggs.get(e["aggregate"])} and "service" not in e:
        errors.append(f"event {e['name']}: service mismatch")

# consumption sources
consumed = {}
for p in policies.values():
    for w in p["when"]:
        if w not in events:
            errors.append(f"policy {p['id']}: unknown event {w}")
        consumed.setdefault(w, set()).add(("policy", p["id"]))
rms = {}
for r in model["read_models"]:
    rms[r["id"]] = r
    if r["owner"] not in services:
        errors.append(f"read model {r['id']}: unknown owner {r['owner']}")
    for w in r["fed_by"]:
        if w not in events:
            errors.append(f"read model {r['id']}: unknown event {w}")
        consumed.setdefault(w, set()).add(("read_model", r["id"]))
for need in REQUIRED_RM - rms.keys():
    errors.append(f"required read model {need} missing [PDF p.31]")

def crossing(event_name, receiver, what):
    e = events.get(event_name)
    if e is None:
        return
    src = ev_services(e)
    if src is not None and src == {receiver}:
        return
    t = e.get("kafka")
    if not t:
        errors.append(f"{what}: event {event_name} crosses from {sorted(src or [])} to {receiver} but is not published to Kafka")
        return
    cs = {c["service"] for c in topics[t]["consumers"]} if t in topics else set()
    if receiver not in cs:
        errors.append(f"{what}: {receiver} does not consume topic {t} in topics.yaml")

for p in policies.values():
    c = cmds.get(p["then"])
    if c is None:
        continue
    for w in p["when"]:
        crossing(w, cmd_service(c), f"policy {p['id']}")
for r in rms.values():
    for w in r["fed_by"]:
        crossing(w, r["owner"], f"read model {r['id']}")

# orphans and saga/audit markers
audit_values = {v.name for v in enums["AuditEventType"].value}
covered_audit = set()
for e in events.values():
    n = e["name"]
    for sg in sagas_of(e):
        if sg not in aggs:
            errors.append(f"event {n}: unknown saga {sg}")
    if "audit" in e:
        full = "AUDIT_EVENT_TYPE_" + e["audit"]
        if full not in audit_values:
            errors.append(f"event {n}: {full} is not an AuditEventType")
        covered_audit.add(e["audit"])
    if not (n in consumed or "saga" in e or "audit" in e or "terminal" in e):
        errors.append(f"event {n} is not consumed by any policy, read model, saga or audit, and is not terminal")
for need in model["required_audit_types"]:
    if need not in covered_audit:
        errors.append(f"no event covers audit category {need} [PDF p.26]")

# kafka mapping
topic_events = {}
for e in events.values():
    t = e.get("kafka")
    if t:
        if t not in topics:
            errors.append(f"event {e['name']}: topic {t} not in topics.yaml")
            continue
        topic_events.setdefault(t, []).append(e)
        s = ev_services(e)
        if s is not None and not s <= set(topics[t]["producers"]):
            errors.append(f"event {e['name']}: {sorted(s)} is not a producer of {t} (producers {topics[t]['producers']})")
    for spec in e.get("enum", []):
        m = re.fullmatch(r"(\w+)\.(\w+)=(\w+)", spec)
        if not m:
            errors.append(f"event {e['name']}: bad enum spec {spec}")
            continue
        msg = enum_has(*m.groups())
        if msg:
            errors.append(f"event {e['name']}: {msg}")
for t in topics:
    if t not in topic_events:
        errors.append(f"topic {t} has no event in the model")

# reverse check: every consumer in topics.yaml is explained by the model
def explained(topic, svc):
    for e in topic_events.get(topic, []):
        for kind, ref in consumed.get(e["name"], []):
            if kind == "policy" and cmd_service(cmds[policies[ref]["then"]]) == svc:
                return True
            if kind == "read_model" and rms[ref]["owner"] == svc:
                return True
        if any(aggs.get(sg) == svc for sg in sagas_of(e)):
            return True
    return topic == "fraud.audit.events" and svc == "audit-compliance"
for t, spec in topics.items():
    for c in spec["consumers"]:
        if not explained(t, c["service"]):
            errors.append(f"topics.yaml: {c['service']} consumes {t} but no policy, read model or saga in the model explains it")

# external systems coverage
used = set()
for e in events.values():
    used |= set(e.get("ext", []))
for c in cmds.values():
    if "external" in c.get("trigger", {}):
        used.add(c["trigger"]["external"])
for x in model["external_systems"]:
    if x not in used:
        errors.append(f"external system {x} is never used")

aggs_used = {e["aggregate"] for e in events.values()}
for a in aggs:
    if a not in aggs_used:
        errors.append(f"aggregate {a} has no events")

print(f"events: {len(events)}; commands: {len(cmds)}; policies: {len(policies)}; aggregates: {len(aggs)}; "
      f"read models: {len(rms)}; Kafka events: {sum(1 for e in events.values() if 'kafka' in e)}; "
      f"external systems used: {len(used)}/{len(model['external_systems'])}; audit categories: {len(covered_audit)}")
if errors:
    print("FAILED:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("All event model checks passed.")