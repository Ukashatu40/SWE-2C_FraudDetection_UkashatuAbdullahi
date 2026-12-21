"""Checks configs/observability against the rest of the design (Day 13). Each check is proven by a planted mistake.

- The SLA numbers per service are those of Day 3 (docs/03-architecture/sla.md), and so are the budgets and the budget policy.
- Every objective names a recording rule and an alert of Day 12 that exist; the latency limits are those of the alert.
- Log retention meets Day 10 (12 months, 3 months online; 180 days for CERT-In).
- The reference masks pass every mask test; no forbidden attribute of the agent is kept in traces.
- Span attributes are those of SpanAttributes.java; each is set by the services that the standard names.
- The tail sampler keeps only known attributes and values; its memory holds the design peak; the slow limit is the p95 target.
- The version of the agent is the one in the Maven build.
"""
import copy
import glob
import re
import sys

import yaml

from observability_lib import Observability, availability_number, budget_minutes, day3_table, mask

PEAK_TPS = 3000  # docs/03-architecture/sla.md, design peak
PLATFORM = "samples/platform"
# Keys of the agent that carry personal data or secrets; they must never be on the allow-list of the redaction processor.
NEVER_KEPT = {"client.address", "user_agent.original", "enduser.id", "url.full", "url.query", "http.request.header.authorization", "db.user", "user.id", "user.email"}


def numbers(text):
    return re.findall(r"[0-9]+(?:\.[0-9]+)?", text.replace(",", ""))


def java_constants(path):
    with open(path) as f:
        return re.findall(r'public static final String \w+ = "([^"]+)";', f.read())


def enum_values(path, enum):
    with open(path) as f:
        body = re.search(r"enum " + enum + r" \{([^}]*)\}", f.read())[1]
    return re.findall(r"([A-Z_]+)\s*=", body) or re.findall(r"\b([A-Z][A-Z_]+)\b", body)


def context():
    """What the checks compare with; read once."""
    with open("configs/monitoring/alerts.yaml") as f:
        alerts = yaml.safe_load(f)
    with open("configs/monitoring/recording.yaml") as f:
        recording = yaml.safe_load(f)
    with open("docs/10-security/compliance.md") as f:
        compliance = f.read()
    with open(f"{PLATFORM}/pom.xml") as f:
        agent = re.search(r"<otel-agent.version>([^<]+)<", f.read())[1]
    sources = {}
    for module in glob.glob(f"{PLATFORM}/*/src/main/java"):
        name = module.split("/")[2]
        sources[name] = "".join(open(p).read() for p in glob.glob(f"{module}/**/*.java", recursive=True))
    return {
        "day3": day3_table(), "day3_text": open("docs/03-architecture/sla.md").read(),
        "alerts": {a["name"]: a for g in alerts["groups"] for a in g["alerts"]},
        "rules": {r["record"] for g in recording["groups"] for r in g["rules"]},
        "compliance": compliance, "agent": agent, "sources": sources,
        "span_attributes": java_constants(f"{PLATFORM}/observability/src/main/java/com/shieldpay/fraud/observe/SpanAttributes.java"),
        "actions": enum_values("api-specs/protobuf/fraud/common/v1/common.proto", "DecisionAction"),
        "refusals": enum_values(f"{PLATFORM}/transaction-ingestion/src/main/java/com/shieldpay/fraud/ingestion/application/Refused.java", "Reason"),
    }


def check_sla(o, c):
    errors, s = [], o.sla
    day3 = c["day3"]
    names = [x["name"] for x in s["services"]]
    if names != list(day3):
        errors.append(f"sla.yaml lists {names}, Day 3 lists {list(day3)}")
    for x in s["services"]:
        row = day3.get(x["name"])
        if not row:
            continue
        latency = list(map(str, x["latency"])) + numbers(x.get("latency_note", "")) if "latency" in x else numbers(x["latency_text"])
        if latency != numbers(row[1]):
            errors.append(f"{x['name']}: latency {latency} differs from Day 3 {numbers(row[1])}")
        for i, key in ((2, "availability"), (3, "peak"), (4, "hard"), (5, "soft")):
            if x[key] != row[i]:
                errors.append(f"{x['name']}: {key} '{x[key]}' differs from Day 3 '{row[i]}'")
    for a in (99.99, 99.95, 99.9):
        if not re.search(rf"\| {re.escape(str(a))}%\s+\| {budget_minutes(a)} minutes", c["day3_text"]):
            errors.append(f"the budget of {a}% ({budget_minutes(a)} minutes) is not that of Day 3")
    for p in s["budget_policy"]:
        if not re.search(rf"\| {re.escape(p['consumed'][0].upper() + p['consumed'][1:])}\s+\|", c["day3_text"]):
            errors.append(f"the budget step '{p['consumed']}' is not one of Day 3")
    for x in s["objectives"]:
        rule = x["sli"].get("rule")
        if rule and rule not in c["rules"]:
            errors.append(f"objective {x['id']}: no recording rule {rule}")
        if x["alert"] not in c["alerts"]:
            errors.append(f"objective {x['id']}: no alert {x['alert']}")
        if "le" in x["sli"] and f'le=~"{x["sli"]["le"]}([.]0)?"' not in c["alerts"].get(x["alert"], {}).get("expr", ""):
            errors.append(f"objective {x['id']}: the alert {x['alert']} does not watch the limit of {x['sli']['le']} ms")
    # Every target of the brief (p.15) and the full-signal ratio of Day 3 has an objective.
    for target in ("p50 below 50 ms", "p95 below 150 ms", "p99 below 200 ms", "99.99%", "99.9%", "95%", "0.5%", "1,000", "0.1%", "inference p99 below 10 ms", "graph query p99 below 50 ms", "99.5%"):
        if not any(target in x["target"] for x in s["objectives"]):
            errors.append(f"the target '{target}' of the brief or of Day 3 has no objective")
    return errors


def check_logging(o, c):
    errors, lg = [], o.logging
    for t in lg["mask_tests"]:
        out = mask(t["in"], lg["masks"])
        if out != t["out"]:
            errors.append(f"mask: {t['in']!r} becomes {out!r}, expected {t['out']!r}")
    if not any(re.search(r"[0-9]{13,19}", t["in"]) and t["out"] == t["in"] for t in lg["mask_tests"]) or not any("[card]" in t["out"] for t in lg["mask_tests"]):
        errors.append("the mask tests need a card number that is masked and a long number that stays")
    if "12 months, 3 months online" not in c["compliance"]:
        errors.append("docs/10-security/compliance.md no longer says 12 months, 3 months online")
    for r in lg["retention"]:
        if r["class"] == "debug":
            continue
        if r["kept_days"] < 365 or r["online_days"] < 90:
            errors.append(f"retention {r['class']}: {r['online_days']} days online, {r['kept_days']} kept; PCI DSS 10.5.1 asks 90 and 365")
        if r["kept_days"] < 180:
            errors.append(f"retention {r['class']}: below the 180 days of CERT-In")
        if not r["hot_days"] <= r["online_days"] <= r["kept_days"]:
            errors.append(f"retention {r['class']}: the phases are not in order")
    for p in lg["per_transaction"]:
        if p["service"] in c["sources"] and "LOG." not in c["sources"][p["service"]]:
            errors.append(f"{p['service']} writes no log line, but the standard promises '{p['lines']}'")
    return errors


def check_tracing(o, c):
    errors, t = [], o.tracing
    names = o.attributes()
    if names != c["span_attributes"]:
        errors.append(f"tracing.yaml attributes {names} differ from SpanAttributes.java {c['span_attributes']}")
    constants = {v: k for k, v in re.findall(r'public static final String (\w+) = "([^"]+)"', open(f"{PLATFORM}/observability/src/main/java/com/shieldpay/fraud/observe/SpanAttributes.java").read())}
    for a in t["attributes"]:
        for service in a["set_by"]:
            if f"SpanAttributes.{constants.get(a['name'], '?')}" not in c["sources"].get(service, ""):
                errors.append(f"{a['name']} should be set by {service}, which does not")
    if t["versions"]["java_agent"] != c["agent"]:
        errors.append(f"tracing.yaml pins the agent {t['versions']['java_agent']}, the build copies {c['agent']}")
    missing = {"service.name", "service.version", "deployment.environment.name"} - set(t["resource_attributes"])
    if missing:
        errors.append(f"the redaction processor would remove {sorted(missing)} from every span; Jaeger could not tell the services apart")
    kept = NEVER_KEPT & set(t["semantic_attributes"] + t["resource_attributes"])
    if kept:
        errors.append(f"traces would keep personal data: {sorted(kept)}")
    known = {"fraud.decision.action": set(c["actions"]), "fraud.submission.result": set(c["refusals"])}
    for p in t["sampling"]["keep"]:
        if "key" in p and p["key"] not in names:
            errors.append(f"sampling policy {p['id']} uses the unknown attribute {p['key']}")
        if p.get("key") in known and not set(p["values"]) <= known[p["key"]]:
            errors.append(f"sampling policy {p['id']}: unknown values {sorted(set(p['values']) - known[p['key']])}")
        if p["policy"] == "ottl":
            p95 = next(x for x in o.sla["objectives"] if x["id"] == "latency-p95")
            if str(p["threshold_ms"]) not in p95["target"]:
                errors.append(f"sampling policy {p['id']} keeps traces above {p['threshold_ms']} ms; the p95 target is '{p95['target']}'")
    for d in t["sampling"]["drop"]:
        if d["key"] not in t["semantic_attributes"]:
            errors.append(f"drop policy {d['id']} uses {d['key']}, which the redaction processor removes before the sampler sees it")
    s, replicas = t["sampling"], 3
    in_flight = PEAK_TPS * s["decision_wait_s"] / replicas
    if s["num_traces"] < 2 * in_flight:
        errors.append(f"num_traces {s['num_traces']} holds less than twice the {in_flight:,.0f} traces in flight per replica at the design peak")
    actions_kept = {v for p in s["keep"] if p.get("key") == "fraud.decision.action" for v in p["values"]}
    if not {"DECISION_ACTION_AUTO_DECLINE", "DECISION_ACTION_MANUAL_REVIEW", "DECISION_ACTION_STEP_UP_AUTH"} <= actions_kept:
        errors.append("not every decision other than an approval is kept (ADR-025)")
    return errors


def check(o, c):
    return check_sla(o, c) + check_logging(o, c) + check_tracing(o, c)


def mistakes():
    def svc(o, name):
        return next(x for x in o.sla["services"] if x["name"] == name)

    def obj(o, id_):
        return next(x for x in o.sla["objectives"] if x["id"] == id_)

    def keep(o, id_):
        return next(p for p in o.tracing["sampling"]["keep"] if p["id"] == id_)

    def retention(o, cls):
        return next(r for r in o.logging["retention"] if r["class"] == cls)
    return [
        ("a p99 of Day 3 changed", lambda o: svc(o, "risk-scoring").update(latency=[14, 35, 49])),
        ("an availability of Day 3 changed", lambda o: svc(o, "rule-engine").update(availability="99.9%")),
        ("a dependency of Day 3 changed", lambda o: svc(o, "feature-store").update(soft="none")),
        ("a service of Day 3 is missing", lambda o: o.sla["services"].pop(7)),
        ("a budget step that Day 3 does not have", lambda o: o.sla["budget_policy"][1].update(consumed="50% to 90%")),
        ("an alert with a typing error", lambda o: obj(o, "model-latency").update(alert="ModelSlw")),
        ("a recording rule that does not exist", lambda o: obj(o, "error-rate")["sli"].update(rule="service:grpc_error:ratio_rate5m")),
        ("the p99 limit is not the one the alert watches", lambda o: obj(o, "latency-p99")["sli"].update(le=200)),
        ("the graph limit is gone", lambda o: obj(o, "graph-latency").update(target="graph query p99 below 80 ms")),
        ("the false positive objective is missing", lambda o: o.sla["objectives"].remove(obj(o, "false-positive-rate"))),
        ("a mask that misses cards of 16 digits", lambda o: o.logging["masks"][0].update(pattern=r"(?<![0-9])[0-9](?:[ -]?[0-9]){12,14}(?![0-9])")),
        ("a mask test that expects a card to stay", lambda o: o.logging["mask_tests"][0].update(out=o.logging["mask_tests"][0]["in"])),
        ("logs online for 30 days only", lambda o: retention(o, "application").update(online_days=30)),
        ("security logs kept 180 days", lambda o: retention(o, "security").update(kept_days=180)),
        ("an attribute that Java does not know", lambda o: o.tracing["attributes"][0].update(name="fraud.txn_id")),
        ("an attribute set by a service that does not set it", lambda o: o.tracing["attributes"][3]["set_by"].append("feature-store")),
        ("the agent of the build is another one", lambda o: o.tracing["versions"].update(java_agent="2.33.0")),
        ("spans lose the name of their service", lambda o: o.tracing["resource_attributes"].remove("service.name")),
        ("traces keep the address of the customer", lambda o: o.tracing["semantic_attributes"].append("client.address")),
        ("a decision action with a typing error", lambda o: keep(o, "not-approved")["values"].append("DECISION_ACTION_DECLINE")),
        ("a policy on an unknown attribute", lambda o: keep(o, "degraded").update(key="fraud.degraded")),
        ("declines are no longer kept", lambda o: keep(o, "not-approved")["values"].remove("DECISION_ACTION_AUTO_DECLINE")),
        ("a drop policy on a removed attribute", lambda o: o.tracing["sampling"]["drop"][0].update(key="http.target")),
        ("slow means 300 ms", lambda o: keep(o, "slow").update(threshold_ms=300)),
        ("the sampler waits a minute and overflows", lambda o: o.tracing["sampling"].update(decision_wait_s=600)),
    ]


def main():
    o, c = Observability(), context()
    errors = check(o, c)
    for name, change in mistakes():
        broken = copy.deepcopy(o)
        change(broken)
        if not set(check(broken, c)) - set(errors):
            errors.append(f"self-test: the mistake '{name}' is not found")
    if errors:
        sys.exit("\n".join(errors))
    s = o.sla
    print(f"observability OK: {len(s['services'])} services equal to Day 3, {len(s['objectives'])} objectives with rules and alerts, "
          f"{len(o.logging['mask_tests'])} mask tests, {len(o.attributes())} span attributes equal to Java, {len(o.tracing['sampling']['keep'])} sampling policies; "
          f"{len(mistakes())} planted mistakes found")


if __name__ == "__main__":
    main()
