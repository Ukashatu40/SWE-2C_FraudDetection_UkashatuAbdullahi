"""Check the rule catalogue (Day 7, brief pp.9 and 32). Run from the repository root.

Usage: check_rules.py <descriptor>
  1. every rule is valid against the JSON Schema, and a set of broken rules is rejected,
  2. 20 rules in the required categories, covering every operator, aggregate and action in use,
  3. fields exist, operators and values fit the field type, windows are registered, thresholds can be reached,
  4. chained rules run after the rules they use and are active together with them,
  5. the rule set names existing versions, and the lifecycle matches the event model.
"""
import copy
import hashlib
import pathlib
import re
import sys

from google.protobuf import descriptor_pb2
from jsonschema import Draft202012Validator, FormatChecker

from rules_lib import CATEGORIES, comparisons, feature_for, load, load_rules, seconds, stream_of

rules = load_rules()
fields = {f["path"]: f for f in load("configs/rules/fields.yaml")["fields"]}
registry = load("configs/features/windows.yaml")
streams = {s["id"]: s for s in registry["streams"]}
validator = Draft202012Validator(load("configs/rules/rule.schema.json"), format_checker=FormatChecker())
fds = descriptor_pb2.FileDescriptorSet()
fds.ParseFromString(open(sys.argv[1], "rb").read())
messages = {f".{f.package}.{m.name}": m for f in fds.file for m in f.message_type}
enums = {e.name: {v.name for v in e.value} for f in fds.file for e in f.enum_type}

NUMERIC = {"gt", "gte", "lt", "lte", "between"}


def semantic_errors(rule, catalogue):
    """Everything the JSON Schema cannot express. Returns a list of messages."""
    errors, by_id = [], {r["rule_id"]: r for r in catalogue}
    for c in comparisons(rule["when"]):
        path, op = c["field"], c["operator"]
        if path.startswith("rules."):
            other = by_id.get(path.split(".")[1])
            if other is None:
                errors.append(f"uses unknown rule {path}")
            elif (other["priority"], other["rule_id"]) >= (rule["priority"], rule["rule_id"]):
                errors.append(f"uses {other['rule_id']}, which runs later or at the same time")
            kind = "boolean"
        elif path not in fields:
            errors.append(f"unknown field {path}")
            continue
        else:
            kind = fields[path]["type"]
        if "temporal_window" in c:
            kind = "number"
            feature = feature_for(rule, c, registry)
            if feature is None:
                errors.append(f"window {c['temporal_window']} over {path} is not registered in configs/features/windows.yaml")
            else:
                stream = streams[stream_of(rule, c["temporal_window"])]
                if stream["scope"] != rule["entity_scope"]:
                    errors.append(f"stream {stream['id']} is kept per {stream['scope']}, the rule is about a {rule['entity_scope']}")
                if feature["aggregate"].startswith("count") and op in ("gt", "gte") and c["value"] >= stream["cap"]:
                    errors.append(f"threshold {c['value']} can never be passed: the stream keeps {stream['cap']} entries")
        if op in NUMERIC and kind != "number":
            errors.append(f"{op} needs a number, {path} is a {kind}")
        if op == "regex":
            if kind != "string":
                errors.append(f"regex needs a string, {path} is a {kind}")
            try:
                re.compile(c["value"])
            except re.error as e:
                errors.append(f"invalid regex: {e}")
        if op == "between" and c["value"][0] > c["value"][1]:
            errors.append("between: lower bound above upper bound")
        if "value_from" in c:
            if c["value_from"] not in fields:
                errors.append(f"unknown field {c['value_from']}")
            elif fields[c["value_from"]]["type"] != kind:
                errors.append(f"compares {path} with {c['value_from']} of another type")
        elif op in ("eq", "neq", "in", "not_in"):
            for v in c["value"] if isinstance(c["value"], list) else [c["value"]]:
                actual = "boolean" if isinstance(v, bool) else "number" if isinstance(v, (int, float)) else "string"
                if actual != kind:
                    errors.append(f"{path} is a {kind}, the value {v!r} is a {actual}")
                allowed = fields.get(path, {}).get("values")
                if allowed and v not in allowed:
                    errors.append(f"{v!r} is not a value of {path}")
    if rule.get("expiry_date", "9999") <= rule["effective_date"]:
        errors.append("expires before it takes effect")
    return errors


def problems(rule, catalogue):
    schema = [f"{'/'.join(map(str, e.absolute_path)) or 'rule'}: {e.message[:120]}" for e in validator.iter_errors(rule)]
    return schema or semantic_errors(rule, catalogue)


errors = []
for r in rules:
    errors += [f"{r.get('rule_id')}: {p}" for p in problems(r, rules)]

# Broken rules. Each must be rejected, otherwise the check above proves little.
by_id = {r["rule_id"]: r for r in rules}


def broken(rule_id, change):
    rule = copy.deepcopy(by_id[rule_id])
    change(rule)
    return rule


NEGATIVE = {
    "missing severity": broken("VEL-001", lambda r: r.pop("severity")),
    "unknown operator": broken("VEL-001", lambda r: r["when"].update(operator="approximately")),
    "unknown property": broken("VEL-001", lambda r: r.update(enabled=True)),
    "in without a list": broken("MCC-001", lambda r: r["when"]["and"][0].update(value="7995")),
    "between with one bound": broken("BEH-001", lambda r: r["when"]["and"][0].update(value=[0])),
    "value and value_from together": broken("GEO-003", lambda r: r["when"]["and"][1].update(value="IN")),
    "and and or in one node": broken("WL-002", lambda r: r["when"].update({"and": r["when"]["or"]})),
    "notify without a template": broken("WL-001", lambda r: r["actions"][1].pop("template")),
    "short circuit without a block": broken("WL-001", lambda r: r.update(actions=[{"type": "flag"}])),
    "evaluation budget too large": broken("VEL-001", lambda r: r.update(max_evaluation_time_ms=50)),
    "unknown field": broken("AMT-001", lambda r: r["when"]["and"][1].update(field="transaction.colour")),
    "text compared with gt": broken("AMT-001", lambda r: r["when"]["and"][1].update(field="transaction.mcc")),
    "misspelt channel": broken("AMT-001", lambda r: r["when"]["and"][0].update(field="transaction.channel", value="POSS")),
    "window that is not registered": broken("VEL-001", lambda r: r["when"]["temporal_window"].update(duration="7m")),
    "threshold above the stream cap": broken("VEL-001", lambda r: r["when"].update(value=500)),
    "window of another entity": broken("VEL-004", lambda r: r.update(entity_scope="network")),
    "chained to a later rule": broken("DEV-002", lambda r: r.update(priority=599)),
    "chained to an unknown rule": broken("DEV-002", lambda r: r["when"]["and"][0].update(field="rules.DEV-999.triggered")),
    "invalid regex": broken("DEV-002", lambda r: r["when"]["and"][1]["or"][2].update(value="(unclosed")),
    "expires before it starts": broken("VEL-001", lambda r: r.update(expiry_date="2026-01-01")),
}
for what, rule in NEGATIVE.items():
    if not problems(rule, rules):
        errors.append(f"broken rule accepted: {what}")

# Catalogue as a whole
if len(by_id) != len(rules):
    errors.append("duplicate rule_id")
count = {c: sum(r["category"] == c for r in rules) for c in CATEGORIES}
if count != CATEGORIES:
    errors.append(f"category counts {count}, the brief asks for {CATEGORIES}")
leaves = [c for r in rules for c in comparisons(r["when"])]
schema = validator.schema["$defs"]
missing = set(schema["comparison"]["properties"]["operator"]["enum"]) - {c["operator"] for c in leaves}
missing |= {a["properties"]["type"]["const"] for a in schema["action"]["oneOf"]} - {a["type"] for r in rules for a in r["actions"]}
if missing:
    errors.append(f"no sample rule uses {sorted(missing)}")
for r in rules:
    for a in r["actions"]:
        if a["type"] == "notify" and f"NOTIFICATION_CHANNEL_{a['channel']}" not in enums["NotificationChannel"]:
            errors.append(f"{r['rule_id']}: {a['channel']} is not a NotificationChannel")

# Field catalogue against the protobuf schema
for path, f in fields.items():
    if f["source"] in ("derived", "reference", "feature"):
        continue
    message = messages[".fraud.common.v1.EnrichedTransaction"]
    for part in f["source"].split("."):
        found = next((x for x in message.field if x.name == part), None) if message else None
        if found is None:
            errors.append(f"field {path}: {f['source']} does not exist in EnrichedTransaction")
            break
        message = messages.get(found.type_name)
batch = {f"feature.{b['name']}" for b in registry["batch"]}
if batch != {p for p in fields if p.startswith("feature.")}:
    errors.append("feature fields and batch features differ")
for f in registry["features"]:
    s = streams.get(f["stream"])
    if s is None or f["of"] not in fields:
        errors.append(f"feature {f['name']}: unknown stream or field")
    elif seconds(f["duration"]) > seconds(s["retention"]):
        errors.append(f"feature {f['name']}: window longer than the retention of {s['id']}")
if len({f["name"] for f in registry["features"]}) != len(registry["features"]):
    errors.append("duplicate feature name")

# Rule set
rule_set = load("configs/rules/rule-set.yaml")
named = rule_set["active"] + rule_set["shadow"]
if sorted(named) != sorted(f"{r['rule_id']}@{r['version']}" for r in rules):
    errors.append("the rule set must name every rule version of the catalogue exactly once")
active = {n.split("@")[0] for n in rule_set["active"]}
for r in rules:
    uses = {c["field"].split(".")[1] for c in comparisons(r["when"]) if c["field"].startswith("rules.")}
    if r["rule_id"] in active and not uses <= active:
        errors.append(f"{r['rule_id']} is active but uses a rule that is not")
    if r["effective_date"] > rule_set["active_from"][:10]:
        errors.append(f"{r['rule_id']} takes effect after the rule set does")

# Backtest report: made with the current configuration? BacktestMain computes the same fingerprint.
digest = hashlib.sha256()
for path in [*sorted(pathlib.Path("configs/rules/catalogue").iterdir()), *(pathlib.Path("configs") / f for f in ("rules/rule-set.yaml", "rules/lifecycle.yaml", "rules/reference-sample.yaml", "rules/simulation.yaml", "features/windows.yaml"))]:
    digest.update(path.name.encode() + path.read_bytes())
if digest.hexdigest()[:16] not in pathlib.Path("docs/06-rules/backtest-report.md").read_text(encoding="utf-8"):
    errors.append("docs/06-rules/backtest-report.md was made with another configuration; run samples/platform/backtest.sh")

# Monitoring: every live metric must exist in the code
monitoring = load("configs/rules/monitoring.yaml")
code = "".join(p.read_text(encoding="utf-8") for p in pathlib.Path("samples/platform/rule-engine/src/main/java").rglob("*.java"))
for m in monitoring["metrics"]:
    if m["live"] and (f'"{m["meter"]}"' not in code or m["meter"] not in m["expr"]):
        errors.append(f"monitoring: {m['name']} uses {m['meter']}, which the rule-engine does not export")
for a in monitoring["alerts"]:
    if a["metric"] not in {m["name"] for m in monitoring["metrics"]}:
        errors.append(f"monitoring: alert {a['name']} uses an unknown metric")

# Lifecycle against the event model
life = load("configs/rules/lifecycle.yaml")
model = load("configs/events/event-model.yaml")
events = {e["name"]: e for e in model["events"]}
commands = {c["name"]: c for c in model["commands"]}
steps = life["transitions"] + [life["rollback"]]
for t in steps:
    e, c = events.get(t["event"]), commands.get(t["command"])
    if e is None or c is None or e["command"] != t["command"]:
        errors.append(f"lifecycle: {t['command']} and {t['event']} do not match the event model")
        continue
    if e.get("audit") != "RULE_CHANGE":
        errors.append(f"lifecycle: {t['event']} is not audited")
    actor = c["trigger"].get("actor", "system")
    if actor != t["actor"]:
        errors.append(f"lifecycle: {t['command']} is triggered by {actor} in the event model, {t['actor']} here")
for t in life["transitions"]:
    if not {t["from"], t["to"]} <= set(life["states"]):
        errors.append(f"lifecycle: unknown state in {t}")
proto_states = {s.removeprefix("RULE_STATUS_").lower() for s in enums["RuleStatus"]} - {"unspecified"}
if proto_states != set(life["states"]):
    errors.append(f"lifecycle states differ from the RuleStatus enum: {proto_states ^ set(life['states'])}")
unused = {n for n, e in events.items() if e["aggregate"] == "Rule"} - {t["event"] for t in steps} - {"rule_drafted", "rule_simulation_completed"}
if unused:
    errors.append(f"lifecycle: events without a transition: {sorted(unused)}")

if errors:
    print("FAILED:", *errors, sep="\n - ")
    sys.exit(1)
print(f"rules: {len(rules)}; comparisons: {len(leaves)}; fields: {len(fields)}; windows: {len(registry['features'])} on {len(streams)} streams; broken rules rejected: {len(NEGATIVE)}")
print("All rule checks passed.")
