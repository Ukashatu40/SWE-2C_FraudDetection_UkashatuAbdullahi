"""Checks the monitoring design (Day 12). Reads only files. Usage (repository root): python samples/monitoring/check_monitoring.py

  1. Every query uses metrics of the catalogue, with labels that they have.
  2. The numbers and severities of the brief (p.15, 22, 23) are in the alerts.
  3. Every alert that an earlier day promised exists, with the same severity and the same time.
  4. Every P1 and P2 has a complete runbook, and runbooks name only metrics and alerts that exist.
  5. Inhibition has no circle, and no alert hides a more urgent one.
  6. Every service is read often enough for its alerts, and Prometheus remembers long enough.
  7. Every severity reaches people; no secret is in the configuration.
  8. Dashboards: the four of the brief, one colour per name, at most eight series, a limit with its source.
  9. The check itself works: deliberate mistakes must each be found.
"""
import copy
import re
import sys

import yaml

from monitoring_lib import SERIES, Monitoring, alertmanager, evaluation, metrics_in, prometheus, seconds

ALWAYS = {"job", "instance", "le", "alertname", "alertstate", "severity", "area", "team"}
# [PDF p.15, 22, 23]: alert, severity, what the query contains, time
BRIEF = [("PipelineDown", "P1", "up{job=", None), ("DetectionRateBelow80", "P1", "< 0.8", None), ("DetectionProbeFailed", "P1", "< 0.8", None), ("LatencySlaBreached", "P2", "> 0.05", 300),
         ("ConsumerLagHigh", "P2", "> 10000", None), ("ConsumerLagAboveTarget", "P3", "> 1000", None), ("ServiceErrorRateHigh", "P2", "> 0.01", None), ("ServiceErrorRateAboveTarget", "P3", "> 0.001", None),
         ("FalsePositiveRateUp", "P3", "> 1.2 * avg_over_time(false_positive_rate[7d])", None), ("ModelInputDrift", "P3", "> 0.25", None), ("CostOverBudget", "P4", "platform_cost_budget", None),
         ("ClientFraudRateHigh", "P2", "> 0.05", None), ("TerminalIncidentSpreads", "P1", "terminal_incident_stores > 3 or terminal_incident_terminals > 50", None), ("TerminalIncidentOpen", "P1", "terminal_incident_terminals", None),
         ("CardDataFound", "P1", "audit_card_data_found_total", None), ("AuditChainBroken", "P1", "audit_chain_broken_total", None)]
URGENCY = {"P1": 1, "P2": 2, "P3": 3, "P4": 4, "none": 5}


def load(path):
    with open(path, encoding="utf-8") as f:
        return yaml.safe_load(f)


def promised():
    """[(alert, severity, condition, source)] of the earlier days."""
    out = []
    for path in ("configs/rules/monitoring.yaml", "configs/ml/monitoring.yaml"):
        out += [(a["name"], a["severity"], a["condition"], path) for a in load(path)["alerts"]]
    fallbacks = load("configs/resilience/fallbacks.yaml")
    for entries in fallbacks.values():
        for e in entries if isinstance(entries, list) else []:
            a = e.get("alert") if isinstance(e, dict) else None
            if isinstance(a, dict):
                out.append((a["name"], a["severity"], a["condition"], "configs/resilience/fallbacks.yaml"))
            elif a:
                out.append((a, None, "", "configs/resilience/fallbacks.yaml"))
    out.append((load("configs/gateway/rate-limits.yaml")["adaptive"]["alert"], "P2", "", "configs/gateway/rate-limits.yaml"))
    return out


def check(m):
    errors, alerts = [], {a["name"]: a for a in m.alerts}
    recorded = {r["record"] for g in m.recording for r in g["rules"]}
    panels = [(d, row, p) for d in m.dashboards["dashboards"] for row in d["rows"] for p in row["panels"]]

    # 1. metrics and labels
    queries = [(a["name"], a["expr"]) for a in m.alerts] + [(r["record"], r["expr"]) for g in m.recording for r in g["rules"]] + [(f"{d['uid']}/{p['title']}", q["expr"]) for d, _, p in panels for q in p["queries"]]
    for where, expr in queries:
        used = metrics_in(expr)
        for name, labels in used.items():
            if name is None or name in recorded:
                continue
            base = name if name in m.catalogue else re.sub(r"_(bucket|count|sum)$", "", name)
            if name not in m.catalogue and base not in m.catalogue:
                errors.append(f"{where}: {name} is not in metrics.yaml")
                continue
            if wrong := labels - set(m.catalogue.get(name, m.catalogue.get(base))["labels"]) - ALWAYS:
                errors.append(f"{where}: {name} has no label {sorted(wrong)}")
    if len(alerts) != len(m.alerts):
        errors.append("two alerts have the same name")

    # 2. and 3. promises
    for name, severity, part, wait in BRIEF:
        a = alerts.get(name)
        if not a or a["severity"] != severity or part not in a["expr"] or wait and seconds(a["for"]) != wait:
            errors.append(f"brief: {name} has to be {severity} with '{part}'" + (f" for {wait} s" if wait else ""))
    for name, severity, condition, source in promised():
        a = alerts.get(name)
        if not a:
            errors.append(f"{source} promises {name}, which does not exist")
        elif severity and a["severity"] != severity:
            errors.append(f"{name} is {a['severity']}, {source} says {severity}")
        elif (t := re.search(r"for (\d+) (minute|day)s?(?: (\d+) seconds)?", condition)) and seconds(a["for"]) != int(t[1]) * {"minute": 60, "day": 86400}[t[2]] + int(t[3] or 0):
            errors.append(f"{name} waits {a['for']}, {source} says {t[0]}")

    # 4. runbooks
    books, known = m.runbooks["alerts"], set(m.catalogue) | recorded
    for a in m.alerts:
        if a["severity"] in ("P1", "P2"):
            b = books.get(a["name"])
            if not b:
                errors.append(f"{a['name']} has no runbook")
                continue
            for part, least in (("symptoms", 1), ("diagnosis", 2), ("remediation", 1), ("escalation", 1), ("over", 1)):
                if len(b.get(part) or []) < least:
                    errors.append(f"runbook {a['name']}: '{part}' is missing or too short")
    for name in books.keys() - {a["name"] for a in m.alerts if a["severity"] in ("P1", "P2")}:
        errors.append(f"runbook {name} belongs to no P1 or P2 alert")
    for name, b in books.items():
        text = yaml.dump(b, width=100000)
        for metric in re.findall(r"\b[a-z][a-z_:]*_(?:total|seconds|seconds_bucket|seconds_count|correct|successful|ratio_rate\w+)\b", text):
            if metric not in known and re.sub(r"_(bucket|count|sum)$", "", metric) not in known:
                errors.append(f"runbook {name}: unknown metric {metric}")
        for panel in re.findall(r"[Pp]anels? \*([^*]+)\*|Tables? \*([^*]+)\*", text):
            if not any(p["title"].startswith((panel[0] or panel[1])) for _, _, p in panels):
                errors.append(f"runbook {name}: no panel '{panel[0] or panel[1]}'")

    # 5. inhibition
    for a in m.alerts:
        for target in a["hides"]:
            if target not in alerts:
                errors.append(f"{a['name']} hides {target}, which does not exist")
            elif URGENCY[alerts[target]["severity"]] < URGENCY[a["severity"]]:
                errors.append(f"{a['name']} ({a['severity']}) hides the more urgent {target}")
            else:
                # The cause has to reach Alertmanager first. If both become true in the same evaluation and the consequence does
                # not wait longer, the order is chance, and a consequence that comes first is sent: a second page.
                t, step = alerts[target], max(seconds(evaluation(a["area"])), seconds(evaluation(alerts[target]["area"])))
                if seconds(t["for"]) < seconds(a["for"]) + step:
                    errors.append(f"{target} waits {t['for']}, not one evaluation ({step} s) longer than {a['name']} ({a['for']}), which hides it")

    def circle(name, path):
        return name in path or any(circle(t, [*path, name]) for t in alerts.get(name, {"hides": []})["hides"])
    errors += [f"{n}: inhibition goes in a circle, both alerts would be hidden" for n in alerts if circle(n, [])]

    # 6. reading
    jobs = {j["job_name"]: j for j in yaml.safe_load(prometheus(m))["scrape_configs"]}
    for s in m.mesh.services:
        if s not in jobs:
            errors.append(f"scrape: {s} is not read")
    by_source = {}
    for name, x in m.catalogue.items():
        if x["state"] != "planned":
            by_source.setdefault(x["from"], []).append(name)
    for a in m.alerts:
        everything = [a["expr"], *(r["expr"] for r in m.rules_for(a["expr"]))]
        for expr in everything:
            windows = [seconds(w) for w in re.findall(r"(?:rate|increase)\([^()]*?\[(\w+)\]", expr)]
            for name in metrics_in(expr):
                source = m.catalogue.get(name, {}).get("from")
                if windows and source in jobs and seconds(jobs[source]["scrape_interval"]) * 4 > min(windows):
                    errors.append(f"{a['name']}: {source} is read every {jobs[source]['scrape_interval']}, too seldom for a window of {min(windows)} s")
        for look in re.findall(r"\[(\d+[dw])|offset (\d+[dw])", " ".join(everything)):
            if seconds(look[0] or look[1]) > m.scrape["retention_days"] * 86400:
                errors.append(f"{a['name']} looks back {look[0] or look[1]}, Prometheus keeps {m.scrape['retention_days']} days")
    keep = next((r["regex"].split("|") for r in jobs.get("api-gateway", {}).get("metric_relabel_configs", [])), [])
    for name in by_source.get("api-gateway", []):
        if name not in keep:
            errors.append(f"scrape: {name} of Envoy is dropped")

    # 7. routing
    text = alertmanager(m)
    am = yaml.safe_load(text)
    receivers = {r["name"] for r in am["receivers"]}
    for r in am["route"]["routes"]:
        if r["receiver"] not in receivers:
            errors.append(f"routing: {r['receiver']} does not exist")
    for level, minutes in (("P1", 5), ("P2", 30)):
        if m.routing["severities"][level]["escalation_min"] != minutes:
            errors.append(f"routing: {level} escalates after {m.routing['severities'][level]['escalation_min']} minutes, the brief says {minutes} (p.15)")
    for a in m.alerts:
        if a["severity"] != "none" and a["severity"] not in m.routing["severities"]:
            errors.append(f"{a['name']}: severity {a['severity']} reaches nobody")
        if "notify" in a and a["notify"] not in m.routing["webhooks"]:
            errors.append(f"{a['name']}: receiver {a['notify']} does not exist")
    for name, i in m.routing["intervals"].items():
        start, end = (int(t[:2]) * 60 + int(t[3:]) for t in i["times"])
        for s in m.routing["severities"].values():
            if s.get("interval") == name and (end - start) * 60 <= 2 * seconds(s["group_interval"]):
                errors.append(f"routing: the window {name} is too short, a mail may never be sent")
            if s.get("interval") == name and seconds(s["repeat"]) >= (86400 if "weekdays" not in i else 7 * 86400):
                errors.append(f"routing: {name} repeats too seldom, every second mail would be missing")
    if found := re.search(r"^\s*-?\s*(routing_key|service_key|api_url|smtp_auth_password|password|credentials):", text, re.M):
        errors.append(f"routing: a secret is written in the file ({found[1]})")
    guard = load("configs/gateway/rate-limits.yaml")["adaptive"]
    if 2 * seconds(m.routing["webhooks"]["gateway-guard"]["repeat"]) > guard["expires_after_s"]:
        errors.append("routing: the guard forgets the alert before it is repeated twice")

    # 8. dashboards
    if [d["title"] for d in m.dashboards["dashboards"]] != ["Transaction Processing", "Fraud Detection", "Case Management", "Infrastructure"]:
        errors.append("dashboards: the brief asks for four (p.35)")
    for d, row, p in panels:
        where = f"{d['uid']}/{p['title']}"
        if len(p.get("series", [])) > len(SERIES):
            errors.append(f"{where}: more than {len(SERIES)} series, the colours would repeat")
        if p["type"] == "timeseries" and len(p["queries"]) > 1 and {q.get("legend") for q in p["queries"]} != set(p.get("series", [])):
            errors.append(f"{where}: every name needs its colour")
        if "limit" in p and not p["limit"].get("basis"):
            errors.append(f"{where}: the limit has no source")
        if not p.get("why"):
            errors.append(f"{where}: no explanation")
    for d in m.dashboards["dashboards"]:
        titles = [p["title"] for x, _, p in panels if x is d]
        errors += [f"{d['uid']}: two panels are called {t}" for t in {t for t in titles if titles.count(t) > 1}]
    return errors


def mistakes():
    def alert(m, name):
        return next(a for a in m.alerts if a["name"] == name)

    def panel(m, title):
        return next(p for d in m.dashboards["dashboards"] for r in d["rows"] for p in r["panels"] if p["title"] == title)
    return [
        ("a metric with a typing error", lambda m: alert(m, "ModelFallback").update(expr="decision_degrated_total > 1")),
        ("a label that the metric does not have", lambda m: alert(m, "CredentialGuessing").update(expr='sum(rate(gateway_check_seconds_count{result="UNAUTHENTICATED"}[5m])) > 10')),
        ("a panel with an unknown metric", lambda m: panel(m, "Heap in use")["queries"][0].update(expr="max(jvm_heap_bytes)")),
        ("detection rate pages at 70%", lambda m: alert(m, "DetectionRateBelow80").update(expr="detection_rate < 0.7")),
        ("latency waits 10 minutes", lambda m: alert(m, "LatencySlaBreached").update({"for": "10m"})),
        ("lag above 10,000 is only P3", lambda m: alert(m, "ConsumerLagHigh").update(severity="P3")),
        ("stores and terminals both needed", lambda m: alert(m, "TerminalIncidentSpreads").update(expr="terminal_incident_stores > 3 and terminal_incident_terminals > 50")),
        ("an alert of Day 8 is missing", lambda m: m.alerts.remove(alert(m, "ModelScoreDrift"))),
        ("an alert waits longer than Day 8 promised", lambda m: alert(m, "FeatureStoreFallback").update({"for": "20m"})),
        ("a P2 without a runbook", lambda m: m.runbooks["alerts"].pop("DiskFillsUp")),
        ("a runbook without escalation", lambda m: m.runbooks["alerts"]["PipelineDown"].update(escalation=[])),
        ("a runbook asks for a metric that does not exist", lambda m: m.runbooks["alerts"]["ModelSlow"]["diagnosis"].append("look at model_queue_seconds")),
        ("a runbook sends to a panel that does not exist", lambda m: m.runbooks["alerts"]["ModelSlow"]["diagnosis"].append("Panel *Model queue*")),
        ("a P2 hides a P1", lambda m: alert(m, "LatencySlaBreached").update(hides=["IngestionUnavailable"])),
        ("two alerts hide each other", lambda m: alert(m, "IngestionUnavailable").update(hides=["PipelineDown"])),
        ("a hidden alert can come before its cause", lambda m: alert(m, "IngestionUnavailable").update({"for": alert(m, "RiskScoringUnavailable")["for"]})),
        ("ingestion is read every 30 seconds", lambda m: m.scrape["services"]["transaction-ingestion"].update({"class": "background"})),
        ("a service is not read", lambda m: m.scrape["services"].pop("feature-store")),
        ("Prometheus forgets after 15 days", lambda m: m.scrape.update(retention_days=15)),
        ("P1 escalates after 15 minutes", lambda m: m.routing["severities"]["P1"].update(escalation_min=15)),
        ("a severity that nobody receives", lambda m: alert(m, "PodRestarts").update(severity="P5")),
        ("the window of the daily mail is too short", lambda m: m.routing["intervals"]["daily-digest"].update(times=["03:00", "03:10"])),
        ("the daily mail comes every second day", lambda m: m.routing["severities"]["P3"].update(repeat="24h")),
        ("the guard hears of the attack once per hour", lambda m: m.routing["webhooks"]["gateway-guard"].update(repeat="1h")),
        ("nine series in one panel", lambda m: panel(m, "Payments by result")["series"].append("OTHER")),
        ("a limit without a source", lambda m: panel(m, "Slower than 200 ms")["limit"].pop("basis")),
        ("the case dashboard is missing", lambda m: m.dashboards["dashboards"].pop(2)),
    ]


def main():
    m = Monitoring()
    errors = check(m)
    for name, change in mistakes():
        broken = copy.deepcopy(m)
        change(broken)
        if not set(check(broken)) - set(errors):
            errors.append(f"self-test: the mistake '{name}' is not found")
    if errors:
        sys.exit("\n".join(errors))
    count = {s: sum(a["severity"] == s for a in m.alerts) for s in ("P1", "P2", "P3", "P4")}
    panels = sum(len(r["panels"]) for d in m.dashboards["dashboards"] for r in d["rows"])
    print(f"monitoring OK: {len(m.catalogue)} metrics, {len(m.alerts)} alerts ({', '.join(f'{n} {s}' for s, n in count.items())}), {len(m.runbooks['alerts'])} runbooks, 4 dashboards with {panels} panels; {len(mistakes())} planted mistakes found")


if __name__ == "__main__":
    main()
