"""Generate the rule catalogue and the lifecycle diagram from configs/rules. Run from the repository root."""
import pathlib

from rules_lib import CATEGORIES, feature_for, load, load_rules

SYMBOL = {"eq": "=", "neq": "≠", "gt": ">", "gte": "≥", "lt": "<", "lte": "≤", "in": "in", "not_in": "not in", "between": "between", "regex": "matches"}
registry = load("configs/features/windows.yaml")
rule_set = load("configs/rules/rule-set.yaml")
life = load("configs/rules/lifecycle.yaml")
rules = load_rules()


def text(rule, c, top=True):
    for key in ("and", "or"):
        if key in c:
            s = f" {key.upper()} ".join(text(rule, x, False) for x in c[key])
            return s if top else f"({s})"
    if "not" in c:
        return f"NOT ({text(rule, c['not'])})"
    left = feature_for(rule, c, registry)["name"] if "temporal_window" in c else c["field"]
    v = c.get("value_from", c.get("value"))
    if isinstance(v, list):
        v = ", ".join(str(x) for x in v)
    elif isinstance(v, bool):
        v = str(v).lower()
    elif isinstance(v, (int, float)):
        v = f"{v:,}"
    return f"{left} {SYMBOL[c['operator']]} {v}".replace("|", "\\|")


def action(a):
    return {"score_adjust": lambda: f"score {a['delta']:+d}", "step_up_auth": lambda: f"step-up {a['method']}",
            "notify": lambda: f"notify {a['channel']}", "flag": lambda: "flag", "block": lambda: "**block**"}[a["type"]]()


L = ["# Rule catalogue (generated)", "",
     "Generated from configs/rules/catalogue/ by samples/rules/generate_rule_docs.py. Do not edit by hand. The design is in [rule-engine-design.md](rule-engine-design.md).", "",
     f"{len(rules)} rules, rule set {rule_set['rule_set_version']}. Rules run in priority order, lowest number first. Thresholds are starting values (ASSUMED unless they come from the brief) and are tuned by simulation.", "",
     "| Order | Rule | Name | Severity | Triggers when | Actions | Mode |", "|---:|---|---|---|---|---|---|"]
for r in rules:
    mode = "shadow" if f"{r['rule_id']}@{r['version']}" in rule_set["shadow"] else "active"
    if r.get("short_circuit"):
        mode += ", short-circuit"
    L.append(f"| {r['priority']} | {r['rule_id']} | {r['name']} | {r['severity']} | {text(r, r['when'])} | {', '.join(map(action, r['actions']))} | {mode} |")
L += ["", "## Why each rule exists", ""]
for category in CATEGORIES:
    L += [f"### {category.replace('_', ' ').capitalize()}", ""]
    for r in (x for x in rules if x["category"] == category):
        limits = "; ".join(f"{k.replace('_', ' ')}: {', '.join(v)}" for k, v in r.get("applies_to", {}).items())
        L.append(f"- **{r['rule_id']}** (per {r['entity_scope']}{'; ' + limits if limits else ''}): {r['description']}")
    L.append("")
L += ["## Windows the rules can use", "", "From configs/features/windows.yaml. A rule with any other window is rejected when it is created.", "",
      "| Feature | Stream | Aggregate | Of | Window |", "|---|---|---|---|---|"]
L += [f"| {f['name']} | {f['stream']} | {f['aggregate']} | {f['of']} | {f['duration']} |" for f in registry["features"]]
pathlib.Path("docs/06-rules/rule-catalogue.md").write_text("\n".join(L) + "\n", encoding="utf-8")

D = ["stateDiagram-v2", f"  [*] --> {life['initial']}: CreateRule (rule-analyst)"]
D += [f"  {t['from']} --> {t['to']}: {t['command']} ({t['actor']})" for t in life["transitions"]]
D += [f"  {s} --> [*]" for s, v in life["states"].items() if v.get("terminal")]
rows = ["| From | To | Command | Who | Condition |", "|---|---|---|---|---|"]
rows += [f"| {t['from']} | {t['to']} | {t['command']} | {t['actor']} | {t['guard']} |" for t in life["transitions"]]
pathlib.Path("diagrams/rules").mkdir(exist_ok=True)
pathlib.Path("diagrams/rules/lifecycle.md").write_text(
    "# Rule lifecycle\n\nGenerated from configs/rules/lifecycle.yaml.\n\n```mermaid\n" + "\n".join(D) + "\n```\n\n" + "\n".join(rows)
    + "\n\n| State | Meaning |\n|---|---|\n" + "\n".join(f"| {s} | {v['description']} |" for s, v in life["states"].items()) + "\n", encoding="utf-8")
m = load("configs/rules/monitoring.yaml")
M = ["# Rule monitoring (generated)", "", "Generated from configs/rules/monitoring.yaml. Do not edit by hand. Source: pp.9, 32.", "",
     "## What can be live and what cannot", "",
     "The brief asks for real-time metrics per rule, including true and false positive rates. Trigger rate and latency are live. Whether an alert was right is known only when a case is closed or a chargeback arrives, 30 to 90 days later (pp.15, 17). These rates are therefore calculated daily and shown per label cohort (read model RM-RULE-EFFECTIVENESS in [cqrs-read-models.md](../04-events/cqrs-read-models.md)), next to the share of labels that have arrived.", "",
     "| Metric | Live | Meaning | Prometheus expression |", "|---|---|---|---|"]
M += [f"| {x['name']} | {'yes' if x['live'] else 'daily'} | {x['meaning']} | {('`' + x['expr'] + '`') if 'expr' in x else 'analytics read model'} |" for x in m["metrics"]]
M += ["", "## Alerts", "", f"Thresholds: {m['thresholds_basis']}.", "", "| Alert | Severity | Condition | Likely cause | First action |", "|---|---|---|---|---|"]
M += [f"| {a['name']} | {a['severity']} | {a['metric']} {a['condition']} | {a['likely']} | {a['action']} |" for a in m["alerts"]]
M += ["", "## Dashboard", "", "One row per rule: trigger rate with its 7 day average, undecided rate, p99 latency, precision and false positive rate by cohort, simulated precision for comparison, version and mode. Grafana: row Rules of [Fraud Detection](../../configs/grafana/fraud-detection.json)."]
pathlib.Path("docs/06-rules/monitoring.md").write_text("\n".join(M) + "\n", encoding="utf-8")
print(f"wrote docs/06-rules/rule-catalogue.md ({len(rules)} rules) and diagrams/rules/lifecycle.md")
