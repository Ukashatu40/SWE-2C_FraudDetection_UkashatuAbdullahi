"""Checks the delivery design (Day 14). Reads only files. Usage (repository root): python samples/delivery/check_delivery.py

  1. Every service of the mesh (Day 10) has a delivery entry with a tier; the decision path is tier 1; tiers match p.17.
  2. Release ways match the brief (p.17) and the mesh; canary steps are 5, 25, 50, 100% (p.16); no pod is lost on a rolling update.
  3. Every measurement of a release and of a chaos experiment uses metrics of the Day 12 catalogue; alerts and panels exist.
  4. Autoscaling cannot exceed the partitions of the topic it reads; a disruption budget never blocks a drain.
  5. Every secret a pod reads is allowed by the Vault policy of its account (Day 10).
  6. Images: distroless, user 1000, the size limit of p.16, the labels, the modules the agent needs.
  7. Disaster recovery: tiers of p.17, stores within the RPO of their tier, failover steps within the RTO, India stays in India
     (ADR-019), DNS detection as configured, MirrorMaker keeps names and translates offsets.
  8. Pipeline: the seven stages of p.36 in order; the budget gate follows the policy of Day 13.
  9. Rendered objects: limits, probes, read-only, non-root, seccomp, namespaces of Day 10, no tag latest.
 10. Schema migrations expand before they contract: a migration that drops or renames must say contract in its name [PDF p.17].
 11. The check itself works: deliberate mistakes must each be found.
"""
import copy
import glob
import json
import os
import re
import sys

import yaml

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "monitoring"))
from delivery_lib import ENVIRONMENTS, Delivery, render  # noqa: E402
from monitoring_lib import Monitoring, metrics_in  # noqa: E402

STAGES = ["source", "build", "test", "scan", "stage", "canary", "production"]  # [PDF p.36]
BRIEF_TIERS = {1: (1, 5), 2: (15, 30), 3: (60, 240)}  # RPO, RTO minutes [PDF p.17]
BRIEF_TIER_1 = ["transaction-ingestion", "rule-engine", "risk-scoring"]  # [PDF p.17]
BRIEF_TIER_2 = ["case-management", "notification", "analytics"]
BRIEF_RELEASE = {"anomaly-detection": "canary", "rule-engine": "blue-green", "transaction-ingestion": "rolling"}  # [PDF p.17]
CHAOS_KINDS = ["pod termination", "network partition", "latency injection", "kafka broker failure", "database failover"]  # [PDF p.17]


class Context:
    """What the checks read besides the delivery sources, loaded once."""

    def __init__(self):
        m = Monitoring()
        self.metrics = set(m.catalogue)
        self.alerts = {a["alert"] if "alert" in a else a["name"] for a in m.alerts}
        self.recording = {r["record"] for g in m.recording for r in g["rules"]}
        self.panels = {}
        for path in glob.glob("configs/grafana/*.json"):
            with open(path) as f:
                board = json.load(f)
            self.panels[board["uid"]] = {p.get("title") for p in board["panels"]}
        with open("configs/prometheus/prometheus.yml") as f:
            self.scrape = f.read()
        with open("samples/platform/grpc-support/src/main/java/com/shieldpay/fraud/grpc/ContainerDefaults.java") as f:
            self.shutdown_s = int(re.search(r'timeout-per-shutdown-phase", "(\d+)s"', f.read())[1])
        self.foundation = [x for x in yaml.safe_load_all(open("configs/kubernetes/foundation.yaml")) if x]


DESTRUCTIVE = re.compile(r"\b(DROP\s+(TABLE|COLUMN|INDEX|CONSTRAINT)|RENAME\s+(TO|COLUMN)|ALTER\s+COLUMN\s+\w+\s+(SET\s+NOT\s+NULL|TYPE))\b", re.I)


def migrations(d):
    """{file: text} of the Flyway migrations of the services; a planted mistake may replace them."""
    if getattr(d, "migrations", None) is None:
        d.migrations = {}
        for path in sorted(glob.glob(f"{d.root}/samples/platform/*/src/main/resources/db/migration/*.sql")):
            with open(path) as f:
                d.migrations[os.path.relpath(path, d.root)] = f.read()
    return d.migrations


def unknown_metrics(ctx, query):
    names = {n for n in metrics_in(query) if n}
    return sorted(n for n in names if n not in ctx.metrics and n not in ctx.recording)


def check(d, ctx):
    errors = []
    s, mesh = d.services, d.mesh
    # 1. coverage and tiers
    for name in mesh.services:
        if name not in s:
            errors.append(f"tier: {name} of the mesh has no delivery entry")
    for name, v in s.items():
        if v.get("tier") not in (1, 2, 3):
            errors.append(f"tier: {name} has no tier")
    for name in BRIEF_TIER_1:
        if s[name]["tier"] != 1:
            errors.append(f"tier: {name} is tier 1 in the brief [PDF p.17]")
    for name in BRIEF_TIER_2:
        if s[name]["tier"] != 2:
            errors.append(f"tier: {name} is tier 2 in the brief [PDF p.17]")
    decision_path = {c["callee"] for c in mesh.calls if c["class"] == "decision-path"}  # configs/grpc/service-policies.yaml (Day 5)
    for name in sorted(decision_path):
        if s[name]["tier"] != 1:
            errors.append(f"tier: {name} answers on the decision path and must be tier 1")
    for o in d.sla["services"]:
        if o["name"] in s and str(o["availability"]).startswith("99.99%") and s[o["name"]]["tier"] != 1:
            errors.append(f"tier: {o['name']} promises {o['availability']} and must be tier 1")
    # 2. releases
    for name, way in BRIEF_RELEASE.items():
        if s[name]["release"] != way:
            errors.append(f"release: {name} is {way} in the brief [PDF p.17], not {s[name]['release']}")
    for name, v in mesh.services.items():
        if v.get("release", "rolling") != s[name]["release"]:
            errors.append(f"release: {name} is {s[name]['release']} here and {v.get('release', 'rolling')} in the mesh")
    rel = d.pipeline["releases"]
    if rel["canary"]["steps"] != [5, 25, 50, 100] or rel["canary"]["steps"] != mesh.mesh["traffic"]["release"]["canary"]["steps"]:
        errors.append("release: canary steps must be 5, 25, 50, 100% [PDF p.16] and the same as the mesh")
    if len(rel["canary"]["pause_minutes"]) != len(rel["canary"]["steps"]) - 1:
        errors.append("release: one pause after every canary step but the last")
    r = rel["rolling"]
    if r["max_unavailable"] != 0:
        errors.append("release: a rolling update must not go below the running capacity (maxUnavailable 0)")
    if r["termination_grace_seconds"] < r["pre_stop_seconds"] + ctx.shutdown_s:
        errors.append(f"release: {r['termination_grace_seconds']} s grace < preStop {r['pre_stop_seconds']} s + shutdown {ctx.shutdown_s} s: calls in flight are cut")
    if rel["blue-green"]["auto_promotion"]:
        errors.append("release: rules change behaviour; a person promotes the new colour [PDF p.17]")
    # 3. measurements, alerts, panels
    if "rollouts_pod_template_hash" not in ctx.scrape:
        errors.append("analysis: Prometheus does not keep the label rollouts_pod_template_hash; no analysis could tell versions apart")
    for name, a in d.pipeline["analyses"].items():
        if bad := unknown_metrics(ctx, a["query"]):
            errors.append(f"analysis {name}: metrics not in the catalogue: {bad}")
        if not any(k in a for k in ("fail_above", "fail_below", "fail_outside")):
            errors.append(f"analysis {name}: no limit")
    for way, names in (("blue-green", rel["blue-green"]["pre_promotion"] + rel["blue-green"]["post_promotion"]), ("canary", rel["canary"]["analysis"])):
        for n in names:
            if n not in d.pipeline["analyses"]:
                errors.append(f"analysis: {way} uses {n}, which is not defined")
    if not any(k in rel["canary"]["analysis"] for k in ("high-scores",)):
        errors.append("analysis: the canary needs a business measure, not only errors [PDF p.16]")
    exps = d.chaos["experiments"]
    names = " ".join(e["name"].lower() for e in exps)
    for kind in CHAOS_KINDS:
        if kind not in names:
            errors.append(f"chaos: no experiment for {kind} [PDF p.17]")
    for e in exps:
        for field in ("hypothesis", "expected", "validate", "dashboards", "alerts"):
            if not e.get(field):
                errors.append(f"chaos {e['id']}: no {field} [PDF p.17]")
        for v in e.get("validate", []):
            if bad := unknown_metrics(ctx, v["query"]):
                errors.append(f"chaos {e['id']}: metrics not in the catalogue: {bad}")
        for alert in e.get("alerts", {}).get("fire", []) + e.get("alerts", {}).get("quiet", []):
            if alert not in ctx.alerts:
                errors.append(f"chaos {e['id']}: alert {alert} does not exist")
        for p in e.get("dashboards", []):
            if p["panel"] not in ctx.panels.get(p["uid"], set()):
                errors.append(f"chaos {e['id']}: panel '{p['panel']}' is not on dashboard {p['uid']}")
    # 4. scaling and disruption
    topics = {t["name"]: t for t in mesh.topics["topics"]}
    for name in d.workloads():
        a, pods = s[name]["autoscale"], d.min_pods(name)
        if a["max"] < pods:
            errors.append(f"autoscale: {name} may have at most {a['max']} pods but needs {pods}")
        if lag := a.get("lag"):
            t = topics.get(lag["topic"])
            if not t or lag["group"] not in {c["group"] for c in t.get("consumers", [])}:
                errors.append(f"autoscale: {name} scales on {lag['group']} of {lag['topic']}, which does not exist")
            elif a["max"] > t["partitions"]:
                errors.append(f"autoscale: {name} may grow to {a['max']} pods, {lag['topic']} has {t['partitions']} partitions: the rest would wait")
        dis = s[name]["disruption"]
        if pods > 1 and dis.get("max_unavailable", 0) >= pods:
            errors.append(f"disruption: {name} may lose all its pods at once")
        if "min_available" in dis and dis["min_available"] >= pods:
            errors.append(f"disruption: {name} keeps {dis['min_available']} of {pods} pods: no drain could ever pass")
    # 5. secrets
    for name, v in s.items():
        for item in v.get("secrets", {}).get("vault_agent", []):
            if not d.vault_path(name, item):
                errors.append(f"vault: {name} reads {item}, which the policy of {d.account(name)} does not allow")
        for ext in v.get("secrets", {}).get("external", []):
            path = d.src["external_secrets"].get(ext, {}).get("vault")
            if not path or path not in d.policies.get(d.account(name), []):
                errors.append(f"vault: {name} gets {ext} from {path}, which the policy of {d.account(name)} does not allow")
    # 6. images
    img = d.image
    for key in ("runtime", "runtime_native"):
        if "distroless" not in img[key] and "alpine" not in img[key]:
            errors.append(f"image: {img[key]} is neither distroless nor Alpine [PDF p.16]")
    if img["user"] != 1000:
        errors.append("image: USER 1000 [PDF p.16]")
    if img["size_limit_mb"] > 100:
        errors.append("image: the limit of p.16 is 100 MB")
    for label in ("version", "revision", "created"):
        if f"org.opencontainers.image.{label}" not in img["labels"]:
            errors.append(f"image: label {label} missing [PDF p.16]")
    for module in ("java.instrument", "jdk.management"):  # the OpenTelemetry agent (Day 13)
        if module not in img["modules"]:
            errors.append(f"image: the agent needs the module {module}")
    for name in d.built():
        text = render_cache(d)[f"samples/platform/{name}/Dockerfile"]
        if "USER 1000" not in text or "HEALTHCHECK" not in text or "EXPOSE" not in text or text.count("FROM ") < 3:
            errors.append(f"image: Dockerfile of {name} lacks a stage, USER, HEALTHCHECK or EXPOSE [PDF p.16]")
    # 7. disaster recovery
    tiers = d.tiers()
    for t, (rpo, rto) in BRIEF_TIERS.items():
        if (tiers[t]["rpo_minutes"], tiers[t]["rto_minutes"]) != (rpo, rto):
            errors.append(f"dr: tier {t} is RPO {rpo} and RTO {rto} minutes [PDF p.17]")
    stores = d.regions["stores"]
    for name, v in mesh.services.items():
        for store in v.get("stores", []):
            st = stores.get(store)
            if not st:
                errors.append(f"dr: store {store} of {name} has no replication plan")
            elif st["tier"] == 1 and st["rpo_seconds"] > tiers[s[name]["tier"]]["rpo_minutes"] * 60:
                errors.append(f"dr: {store} may lose {st['rpo_seconds']} s, {name} is tier {s[name]['tier']}")
            elif s[name]["tier"] == 1 and st["tier"] != 1 and not st.get("rto_minutes") and store != "object-storage":
                errors.append(f"dr: {name} is tier 1 and depends on {store}, which has no tier-1 plan or fallback time")
    for cell, c in d.regions["cells"].items():
        if c["primary"]["region"] == c["secondary"]["region"]:
            errors.append(f"dr: cell {cell} has one region")
    india = d.regions["cells"]["india"]
    if not (india["primary"]["region"].startswith("ap-south-") and india["secondary"]["region"].startswith("ap-south-")):
        errors.append("dr: the India cell leaves India (ADR-019, RBI storage)")
    f = d.regions["failover"]
    if sum(x["seconds"] for x in f["steps"]) != f["target_seconds"]:
        errors.append("dr: the failover steps do not add up to the target")
    if f["target_seconds"] > f["rto_seconds"] or f["rto_seconds"] != tiers[1]["rto_minutes"] * 60:
        errors.append("dr: the failover misses the RTO of tier 1")
    hc = d.regions["dns"]["health_check"]
    detect = next(x["seconds"] for x in f["steps"] if x["step"] == "detect")
    if hc["interval_seconds"] not in (10, 30) or detect != hc["interval_seconds"] * hc["failure_threshold"]:
        errors.append("dr: detection time differs from the Route 53 health check (10 or 30 s x failures)")
    b = d.regions["budget"]
    good = next(o for o in d.sla["objectives"] if o["id"] == "availability-critical")["sli"]["good_share"]
    if abs(b["minutes_per_30_days"] - 30 * 24 * 60 * (1 - good)) > 0.01 or abs(b["failover_minutes"] - f["target_seconds"] / 60) > 0.05:
        errors.append("dr: budget figures differ from the objective or the failover target")
    mm = d.regions["mirrormaker"]
    if not mm["replication_policy"].endswith("IdentityReplicationPolicy") or not mm["settings"].get("sync.group.offsets.enabled") or not mm["settings"].get("emit.checkpoints.enabled"):
        errors.append("dr: MirrorMaker must keep topic names and translate offsets [PDF p.17]")
    # 8. pipeline
    if [x["id"] for x in d.pipeline["stages"]] != STAGES:
        errors.append(f"pipeline: stages must be {STAGES} [PDF p.36]")
    g = d.pipeline["budget_gate"]
    if (g["warn_above"], g["stop_above"]) != (0.5, 1.0) or "50%" not in str(d.sla["budget_policy"]) or "100%" not in str(d.sla["budget_policy"]):
        errors.append("pipeline: the budget gate differs from the policy of Day 13 (50% canary only, 100% freeze)")
    # 9. rendered objects
    namespaces = {x["metadata"]["name"] for x in ctx.foundation if x["kind"] == "Namespace"} | {"monitoring"}
    services = {(x["metadata"]["namespace"], x["metadata"]["name"]) for x in ctx.foundation if x["kind"] == "Service"}
    for name in d.workloads():
        docs = [x for x in yaml.safe_load_all(render_cache(d)[f"samples/kubernetes/base/{name}.yaml"]) if x]
        work = next(x for x in docs if x["kind"] in ("Deployment", "Rollout"))
        ns = work["metadata"]["namespace"]
        if ns not in namespaces:
            errors.append(f"objects: {name} is in {ns}, which no zone has")
        if (ns, name) not in services and not any(x["kind"] == "Service" and x["metadata"]["name"] == name for x in docs):
            errors.append(f"objects: {name} has no ClusterIP Service [PDF p.16]")
        pod = work["spec"]["template"]["spec"]
        if not pod["securityContext"].get("runAsNonRoot") or pod["securityContext"].get("seccompProfile", {}).get("type") != "RuntimeDefault":
            errors.append(f"objects: {name} may run as root or without seccomp")
        for c in pod["containers"]:
            lim = c.get("resources", {})
            if not lim.get("requests", {}).get("cpu") or not lim.get("limits", {}).get("memory"):
                errors.append(f"objects: {name}/{c['name']} has no requests or memory limit [PDF p.16]")
            if not c.get("securityContext", {}).get("readOnlyRootFilesystem"):
                errors.append(f"objects: {name}/{c['name']} can write its image")
            if c["image"].endswith(":latest") or ":" not in c["image"].rsplit("/", 1)[-1]:
                errors.append(f"objects: {name}/{c['name']} has no pinned image")
            if c["name"] != "envoy" and not all(c.get(p) for p in ("startupProbe", "readinessProbe", "livenessProbe")):
                errors.append(f"objects: {name}/{c['name']} lacks a probe")
        if s[name]["autoscale"]["max"] > 1:
            hpa = next((x for x in docs if x["kind"] == "HorizontalPodAutoscaler"), None)
            if not hpa or hpa["spec"]["scaleTargetRef"]["kind"] != work["kind"]:
                errors.append(f"objects: {name} has no autoscaler for its {work['kind']}")
        if d.min_pods(name) > 1 and not any(x["kind"] == "PodDisruptionBudget" for x in docs):
            errors.append(f"objects: {name} has no disruption budget [PDF p.16]")
    # 10. expand, then contract
    for path, text in migrations(d).items():
        if DESTRUCTIVE.search(text) and "__contract_" not in os.path.basename(path):
            errors.append(f"migration: {path} drops or renames; the running version still reads it. Expand first, contract in a later release named V<n>__contract_<what>.sql")
    for env in ENVIRONMENTS + ("production",):
        if env not in d.src["environments"]:
            errors.append(f"environments: {env} missing [PDF p.16]")
    return errors


_cache = {}


def render_cache(d):
    key = id(d)
    if key not in _cache:
        _cache.clear()
        _cache[key] = render(d)
    return _cache[key]


def mistakes():
    svc = lambda name: (lambda d: d.services[name])  # noqa: E731
    exp = lambda i: (lambda d: next(e for e in d.chaos["experiments"] if e["id"] == i))  # noqa: E731
    return [
        ("a brief tier-1 service in tier 2", lambda d: svc("rule-engine")(d).update(tier=2)),
        ("a service of the decision path in tier 2", lambda d: svc("feature-store")(d).update(tier=2)),
        ("rule-engine released as a canary", lambda d: svc("rule-engine")(d).update(release="canary")),
        ("canary jumps to 50%", lambda d: d.pipeline["releases"]["canary"].update(steps=[50, 100])),
        ("a rolling update drops a pod first", lambda d: d.pipeline["releases"]["rolling"].update(max_unavailable=1)),
        ("grace shorter than the shutdown", lambda d: d.pipeline["releases"]["rolling"].update(termination_grace_seconds=20)),
        ("rules promoted without a person", lambda d: d.pipeline["releases"]["blue-green"].update(auto_promotion=True)),
        ("an analysis reads a metric that does not exist", lambda d: d.pipeline["analyses"]["errors"].update(query="sum(rate(grpc_calls_failed_total[5m]))")),
        ("the canary watches only errors", lambda d: d.pipeline["releases"]["canary"].update(analysis=["errors", "latency"])),
        ("no Kafka broker experiment", lambda d: exp("CH-04")(d).update(name="Broker restart")),
        ("an experiment without a hypothesis", lambda d: exp("CH-01")(d).pop("hypothesis")),
        ("an experiment expects an alert that does not exist", lambda d: exp("CH-03")(d)["alerts"]["fire"].append("ModelTimeout")),
        ("an experiment points to a panel that does not exist", lambda d: exp("CH-02")(d)["dashboards"].append({"uid": "fraud-infrastructure", "panel": "Network"})),
        ("more consumers than partitions", lambda d: svc("graph-analysis")(d)["autoscale"].update(max=40)),
        ("autoscaling on a group that does not exist", lambda d: svc("graph-analysis")(d)["autoscale"]["lag"].update(group="graph")),
        ("a budget that blocks every drain", lambda d: svc("rule-engine")(d).update(disruption={"min_available": 6})),
        ("rule-engine reads the card key", lambda d: svc("rule-engine")(d).update(secrets={"vault_agent": ["identity/card"]})),
        ("a Debian image with a shell", lambda d: d.image.update(runtime="debian:13")),
        ("the agent cannot attach", lambda d: d.image["modules"].remove("java.instrument")),
        ("tier 1 may lose 5 minutes", lambda d: d.src["tiers"][1].update(rpo_minutes=5)),
        ("Redis may lose 2 minutes", lambda d: d.regions["stores"]["redis-features"].update(rpo_seconds=120)),
        ("India fails over to Singapore", lambda d: d.regions["cells"]["india"]["secondary"].update(region="ap-southeast-1")),
        ("failover slower than the RTO", lambda d: (d.regions["failover"]["steps"][3].update(seconds=300), d.regions["failover"].update(target_seconds=395))),
        ("detection faster than Route 53 can see", lambda d: d.regions["failover"]["steps"][0].update(seconds=10)),
        ("MirrorMaker renames topics", lambda d: d.regions["mirrormaker"].update(replication_policy="org.apache.kafka.connect.mirror.DefaultReplicationPolicy")),
        ("no scan stage", lambda d: d.pipeline["stages"].pop(3)),
        ("the budget gate freezes at 150%", lambda d: d.pipeline["budget_gate"].update(stop_above=1.5)),
        ("a container without memory limit", lambda d: svc("feature-store")(d)["resources"].pop("memory")),
        ("a migration drops a column in one step", lambda d: setattr(d, "migrations", {**migrations(d), "x/V2__amount.sql": "ALTER TABLE payment DROP COLUMN amount_minor;"})),
    ]


def main():
    ctx = Context()
    d = Delivery()
    errors = check(d, ctx)
    for name, change in mistakes():
        broken = copy.deepcopy(d)
        change(broken)
        if not set(check(broken, ctx)) - set(errors):
            errors.append(f"self-test: the mistake '{name}' is not found")
    if errors:
        sys.exit("\n".join(errors))
    print(f"delivery OK: {len(d.services)} services ({len(d.built())} images, {len(d.workloads())} pods), {len(d.chaos['experiments'])} chaos experiments, "
          f"{len(d.regions['cells'])} cells; {len(mistakes())} planted mistakes found")


if __name__ == "__main__":
    main()
