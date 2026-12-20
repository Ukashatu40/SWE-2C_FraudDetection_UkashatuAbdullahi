"""Check the ML, risk scoring and fallback configuration. Run from the repository root.

Checks the files against each other, and proves with broken copies that the checks can fail.
"""
import copy
import json
import pathlib
import re
import sys

import jsonschema

from ml_lib import STUDY, load, study_fingerprint, study_rows, training_fingerprint, twelve_services

GROUPS = {"transaction", "cardholder", "velocity", "distance", "device_network", "derived"}  # [PDF p.10]


def collect():
    models = {p.parent.name: json.loads(p.read_text()) for p in pathlib.Path("samples/platform/models").glob("*/model.json")}
    return {"features": load("configs/ml/features.yaml"), "windows": load("configs/features/windows.yaml"), "deployment": load("configs/ml/deployment.yaml"), "monitoring": load("configs/ml/monitoring.yaml"),
            "promotion": load("configs/ml/champion-challenger.yaml"), "fallbacks": load("configs/resilience/fallbacks.yaml"), "policy": load("configs/risk-scoring/policy.yaml"), "models": models,
            "service": load("samples/platform/anomaly-detection/src/main/resources/application.yaml"), "events": pathlib.Path("configs/events/event-model.yaml").read_text()}


def problems(c):
    e = []
    need = lambda ok, text: None if ok else e.append(text)  # noqa: E731
    features = c["features"]["features"]
    names = [f["name"] for f in features]
    store = {f["name"] for f in c["windows"]["features"]} | {f["name"] for f in c["windows"]["batch"]}
    need(len(names) == len(set(names)), "a model feature is listed twice")
    need({f["group"] for f in features} == GROUPS, "the six feature categories of p.10 are not all covered")
    for f in features:
        if f["tier"] in ("realtime", "batch"):
            for n in f.get("needs", [f["name"]]):
                need(n in store, f"{f['name']} needs {n}, which feature-store does not have")
    need(not {f["name"] for f in c["features"]["later"]} & set(names), "a feature is both used and postponed")

    schema = json.loads(pathlib.Path("configs/ml/model.schema.json").read_text())
    for version, m in c["models"].items():
        for error in jsonschema.Draft202012Validator(schema).iter_errors(m):
            e.append(f"model {version}: {error.message}")
        need(m.get("version") == version, f"model {version} says it is {m.get('version')}")
        need(m.get("training", {}).get("config_fingerprint") == training_fingerprint(), f"model {version} was trained with other settings; run samples/platform/train.sh")
        need(m.get("features") == names, f"model {version} has another feature list")
    d = c["deployment"]
    roles = [d["champion"], *([d["canary"]["version"]] if d["canary"]["version"] else []), *d["challengers"]]
    need(len(roles) == len(set(roles)), "a model version has two roles")
    for v in roles:
        need(v in c["models"], f"deployed model {v} is not in the registry")
    need(d["canary"]["percent"] == c["promotion"]["canary"]["percent"] == 5, "the canary share must be 5% [PDF p.33]")
    need(c["promotion"]["shadow"]["minimum_days"] >= 7, "a challenger runs in shadow for at least 7 days [PDF p.33]")

    drift, service = c["monitoring"]["drift"], c["service"]["anomaly-detection"]["drift"]
    need(drift["psi_alert"] == 0.25 and drift["check_every"] == "1h", "PSI is checked every hour with a limit of 0.25 [PDF p.33]")
    need(service["schedule"] == "0 0 * * * *" and service["window"] == drift["window"] and service["minimum"] == drift["minimum_transactions"], "the service does not use the drift settings of monitoring.yaml")
    metrics = {m["name"] for m in c["monitoring"]["metrics"]}
    for a in c["monitoring"]["alerts"]:
        need(a["metric"] in metrics, f"alert {a['name']} uses an unknown metric")
    code = "".join(p.read_text() for p in pathlib.Path("samples/platform/anomaly-detection/src/main").rglob("*.java"))
    for m in c["monitoring"]["metrics"]:
        need(m["source"] != "prometheus" or f'"{m["meter"]}"' in code, f"metric {m['name']}: the service has no meter {m.get('meter')}")
    need({r["trigger"] for r in c["monitoring"]["retraining"]} == {"psi", "detection_rate", "calendar"}, "the three retraining triggers of p.33 are needed")
    for r in c["monitoring"]["retraining"]:
        need(re.search(rf"name: {r['event']}\b", c["events"]), f"retraining event {r['event']} is not in the event model")

    f = c["fallbacks"]
    listed = [s["service"] for s in f["services"]]
    need(sorted(listed) == sorted(twelve_services()) and len(listed) == 12, f"every one of the 12 services needs exactly one fallback: {set(twelve_services()) ^ set(listed)}")
    rows = study_rows()
    for s in [*f["services"], *f["dependencies"]]:
        need("study" not in s or s["study"] in rows, f"{s.get('service', s.get('name'))}: no such row in the decision study")
    alerts = [s["alert"]["name"] for s in f["services"]]
    need(len(alerts) == len(set(alerts)), "two services share an alert")
    for s in f["services"]:
        need(s["path"] != "decision" or s["alert"]["severity"] in ("P1", "P2"), f"{s['service']} is on the decision path, so its alert must be P1 or P2")

    p = c["policy"]
    default = [x for x in p["profiles"] if not {"market", "channel", "product"} & set(x)]
    need([(x["approve_below"], x["review_from"], x["decline_from"]) for x in default] == [(200, 600, 800)], "the default profile must have the bands of p.12")
    need(p["fallbacks"]["ml"]["approve_below"] < 200 and p["fallbacks"]["graph"]["margin"] > 0, "p.25 asks for a lower approval limit without ML and a margin without the graph")
    return e


config = collect()
found = problems(config)
champion = config["deployment"]["champion"]
if f"`{study_fingerprint(champion)}`" not in pathlib.Path(STUDY).read_text():
    found.append("the decision study is older than the configuration; run samples/platform/decision-study.sh")

broken = {
    "a service without a fallback": lambda c: c["fallbacks"]["services"].pop(),
    "a feature that nobody calculates": lambda c: c["features"]["features"].append({"name": "x", "group": "velocity", "tier": "realtime"}),
    "a missing feature category": lambda c: c["features"].update(features=[f for f in c["features"]["features"] if f["group"] != "distance"]),
    "a champion that is not registered": lambda c: c["deployment"].update(champion="1999.1.1"),
    "a challenger that is also the champion": lambda c: c["deployment"].update(challengers=[c["deployment"]["champion"]]),
    "a model without a data set size": lambda c: c["models"][champion]["training"].pop("rows"),
    "a shadow period of 3 days": lambda c: c["promotion"]["shadow"].update(minimum_days=3),
    "a service with another drift window": lambda c: c["service"]["anomaly-detection"]["drift"].update(window="1h"),
    "a metric that the service does not export": lambda c: c["monitoring"]["metrics"][0].update(meter="nothing"),
    "two services with the same alert": lambda c: c["fallbacks"]["services"][0]["alert"].update(name=c["fallbacks"]["services"][1]["alert"]["name"]),
    "other default bands": lambda c: c["policy"]["profiles"][0].update(approve_below=300),
}
for name, change in broken.items():
    sample = copy.deepcopy(config)
    change(sample)
    if len(problems(sample)) <= len(problems(config)):
        found.append(f"the checks do not notice {name}")
for f in found:
    print("ERROR", f)
print(f"{len(config['features']['features'])} features, {len(config['models'])} models, {len(config['fallbacks']['services'])} fallbacks, {len(broken)} broken samples")
print("All ML checks passed." if not found else f"{len(found)} PROBLEMS")
sys.exit(bool(found))
