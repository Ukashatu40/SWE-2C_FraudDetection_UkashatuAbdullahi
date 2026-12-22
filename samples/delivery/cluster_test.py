"""Runs the generated Kubernetes objects and the release ways in a real cluster under load (Day 14).

k3s in one Docker container with Argo Rollouts 1.11.0. Day 10's namespaces, Services and NetworkPolicies are applied first, then the
development overlay of samples/kubernetes for risk-scoring, rule-engine and feature-store, with the images that image_test.py
built and Redis as the feature store. A client on the host calls risk-scoring all the time (ComputeScore with real payments), on a
kept connection and on a new connection per call, while the test:

  release-rolling      rolls feature-store to a new version (maxSurge 25%, maxUnavailable 0, preStop, drain)
  release-blue-green   releases rule-engine blue-green: preview, a call to the preview, promotion, switch of the Service
  CH-01                kills a rule-engine pod without warning
  CH-02                cuts rule-engine off from feature-store (the NetworkPolicy of Day 10 without that rule)
  CH-06                stops Redis

Every step must end with zero calls without an answer; the decisions made without rules are counted. Writes
samples/delivery/results/cluster.json, which deployment.md and chaos.md show. Changes made for the test, and why:
  - images are the local test images, tagged with the registry name of the manifests; nothing is pulled but Argo Rollouts and Redis
  - feature-store talks to one Redis without TLS (the managed endpoint and its certificate do not exist here), password from a Secret
    the test writes (External Secrets is not installed)
  - the analyses of the blue-green release need Prometheus and are removed; the test checks the preview itself and promotes
  - the Services the client calls are NodePorts, and one NetworkPolicy lets the client in
  - anomaly-detection and graph-analysis do not run: every decision is degraded "ml" and "graph"; the test counts "rules" (rule-engine
    did not answer) and "rules:partial" (it answered, some rules undecided because a window missed its deadline)

Usage (repository root, after image_test.py --build): python samples/delivery/cluster_test.py [--keep]. Run it alone: it measures.
"""
import argparse
import datetime
import json
import os
import platform
import statistics
import subprocess
import sys
import tempfile
import threading
import time
import urllib.request

import yaml

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from delivery_lib import Delivery  # noqa: E402

os.environ["GRPC_ENABLE_FORK_SUPPORT"] = "0"
import grpc  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
NAME, K3S, REDIS = "fraud-delivery-test", "rancher/k3s:v1.36.8-k3s1", "redis:8"
SERVICES = ("feature-store", "rule-engine", "risk-scoring")
PORTS = {"risk-scoring": 30090, "rule-engine-preview": 30091, "rule-engine": 30092}
RESULTS = os.path.join(ROOT, "samples/delivery/results/cluster.json")
PASSWORD = "local-test-only"


def sh(*cmd, text=None, check=True, timeout=600):
    r = subprocess.run(cmd, input=text, capture_output=True, text=True, timeout=timeout)
    if check and r.returncode:
        raise SystemExit(f"failed: {' '.join(cmd)[:200]}\n{r.stdout[-1500:]}\n{r.stderr[-2000:]}")
    return r.stdout


def kubectl(*args, **kw):
    return sh("docker", "exec", "-i", NAME, "kubectl", *args, **kw)


def apply(docs):
    return kubectl("apply", "-f", "-", text="---\n".join(yaml.safe_dump(x, sort_keys=False) for x in docs))


def docs_of(path):
    with open(path) as f:
        return [x for x in yaml.safe_load_all(f) if x]


# ------------------------------------------------------------------ the cluster
def start_cluster(d):
    sh("docker", "rm", "-f", "-v", NAME, check=False)
    ports = []
    for p in PORTS.values():
        ports += ["-p", f"127.0.0.1:{p}:{p}"]
    sh("docker", "run", "-d", "--privileged", "--name", NAME, "--memory", "6g", *ports, K3S, "server", "--disable=traefik,metrics-server,servicelb,local-storage")
    for _ in range(90):
        if "Ready" in sh("docker", "exec", NAME, "kubectl", "get", "nodes", "--no-headers", check=False) and "coredns" in kubectl("-n", "kube-system", "get", "deploy", check=False):
            break
        time.sleep(2)
    node = kubectl("get", "nodes", "-o", "jsonpath={.items[0].metadata.name}")
    kubectl("label", "node", node, "topology.kubernetes.io/zone=zone-a", "--overwrite")
    # the images of image_test.py under the names of the manifests; 0.1.1 is the same build as the "new version" of a release
    images = []
    for s in SERVICES:
        for tag in ("0.1.0", "0.1.1"):
            sh("docker", "tag", f"swe2c/{s}:test", f"{d.image['registry']}/{s}:{tag}")
            images.append(f"{d.image['registry']}/{s}:{tag}")
    if subprocess.run(["docker", "image", "inspect", REDIS], capture_output=True).returncode:
        sh("docker", "pull", "-q", REDIS)
    images.append(REDIS)
    save = subprocess.Popen(["docker", "save", *images], stdout=subprocess.PIPE)
    load = subprocess.run(["docker", "exec", "-i", NAME, "ctr", "-n", "k8s.io", "images", "import", "-"], stdin=save.stdout, capture_output=True, text=True)
    save.wait()
    if load.returncode:
        raise SystemExit(load.stderr[-2000:])
    for image in images[:-1]:
        sh("docker", "rmi", image, check=False)


def install_rollouts(d):
    version = d.pipeline["tools"]["rollouts"].split()[-1].lstrip("v")
    url = f"https://github.com/argoproj/argo-rollouts/releases/download/v{version}/install.yaml"
    with urllib.request.urlopen(url, timeout=60) as r:
        manifest = r.read().decode()
    kubectl("create", "namespace", "argo-rollouts")
    kubectl("-n", "argo-rollouts", "apply", "--server-side", "-f", "-", text=manifest)  # its CRDs are too large for the annotation of a client-side apply
    kubectl("-n", "argo-rollouts", "rollout", "status", "deploy/argo-rollouts", "--timeout=300s")
    return version


def objects(d):
    """Day 10 first (namespaces, accounts, Services, policies), then the development overlay of the three services."""
    keep_ns = {"fraud-decision", "fraud-data"}
    out = [x for x in docs_of(f"{ROOT}/configs/kubernetes/foundation.yaml")
           if (x["kind"] == "Namespace" and x["metadata"]["name"] in keep_ns) or (x["kind"] in ("Service", "ServiceAccount") and x["metadata"]["name"] in SERVICES)]
    for ns in keep_ns:
        out += docs_of(f"{ROOT}/configs/kubernetes/network-policies/{ns}.yaml")
    out += [x for x in docs_of(f"{ROOT}/samples/kubernetes/base/common.yaml") if x["kind"] == "PriorityClass"]
    sh("docker", "exec", NAME, "rm", "-rf", "/tmp/k")
    sh("docker", "cp", f"{ROOT}/samples/kubernetes", f"{NAME}:/tmp/k")
    rendered = [x for x in yaml.safe_load_all(kubectl("kustomize", "/tmp/k/overlays/development")) if x]
    for x in rendered:
        name, kind = x["metadata"]["name"], x["kind"]
        app = x["metadata"].get("labels", {}).get("app", name)
        if app not in SERVICES or kind not in ("ConfigMap", "Deployment", "Rollout", "Service"):
            continue
        if kind == "Rollout":
            bg = x["spec"]["strategy"]["blueGreen"]
            bg.pop("prePromotionAnalysis", None)
            bg.pop("postPromotionAnalysis", None)
            bg["scaleDownDelaySeconds"] = 60
            x["spec"]["replicas"] = 2  # one to kill, one to answer
        if kind == "ConfigMap" and name == "feature-store-config":
            x["data"].update({"REDIS_URI": "redis://redis-features.fraud-data:6380", "REDIS_CLUSTER": "false"})
        out.append(x)
    out.append({"apiVersion": "v1", "kind": "Secret", "metadata": {"name": "redis-features", "namespace": "fraud-decision"}, "stringData": {"REDIS_PASSWORD": PASSWORD}})
    out += redis()
    for svc in out:  # NodePorts for the client on the host
        if svc["kind"] == "Service" and svc["metadata"]["name"] in PORTS:
            svc["spec"]["type"] = "NodePort"
            for p in svc["spec"]["ports"]:
                if p["name"] == "grpc":
                    p["nodePort"] = PORTS[svc["metadata"]["name"]]
    out.append({"apiVersion": "networking.k8s.io/v1", "kind": "NetworkPolicy", "metadata": {"name": "test-client", "namespace": "fraud-decision"},
                "spec": {"podSelector": {"matchExpressions": [{"key": "app", "operator": "In", "values": ["risk-scoring", "rule-engine"]}]},
                         "policyTypes": ["Ingress"], "ingress": [{"from": [{"ipBlock": {"cidr": "0.0.0.0/0"}}], "ports": [{"protocol": "TCP", "port": 9090}]}]}})
    return out


def redis():
    labels = {"app": "redis-features"}
    return [{"apiVersion": "apps/v1", "kind": "Deployment", "metadata": {"name": "redis-features", "namespace": "fraud-data", "labels": labels},
             "spec": {"replicas": 1, "selector": {"matchLabels": labels}, "template": {"metadata": {"labels": labels}, "spec": {
                 # fraud-data enforces the Pod Security level restricted (Day 10): the test's Redis must meet it too
                 "securityContext": {"runAsNonRoot": True, "runAsUser": 999, "runAsGroup": 999, "seccompProfile": {"type": "RuntimeDefault"}},
                 "containers": [{"securityContext": {"allowPrivilegeEscalation": False, "capabilities": {"drop": ["ALL"]}},
                 "name": "redis", "image": REDIS, "args": ["--port", "6380", "--requirepass", PASSWORD, "--save", "", "--appendonly", "no"],
                 "ports": [{"containerPort": 6380}], "readinessProbe": {"tcpSocket": {"port": 6380}, "periodSeconds": 2}}]}}}},
            {"apiVersion": "v1", "kind": "Service", "metadata": {"name": "redis-features", "namespace": "fraud-data", "labels": labels},
             "spec": {"selector": labels, "ports": [{"name": "redis", "port": 6380, "targetPort": 6380}]}}]


def ready(timeout=420):
    deadline = time.time() + timeout
    while time.time() < deadline:
        pods = json.loads(kubectl("get", "pods", "-A", "-o", "json"))["items"]
        mine = [p for p in pods if p["metadata"]["namespace"] in ("fraud-decision", "fraud-data")]
        if mine and all(p["status"].get("phase") == "Running" and all(c.get("ready") for c in p["status"].get("containerStatuses", [])) for p in mine):
            return
        time.sleep(3)
    lines = []
    for p in mine:
        if not all(c.get("ready") for c in p["status"].get("containerStatuses", [])):
            ns, name = p["metadata"]["namespace"], p["metadata"]["name"]
            events = kubectl("-n", ns, "get", "events", "--field-selector", f"involvedObject.name={name}", "-o", "custom-columns=R:.reason,M:.message", "--no-headers", check=False)
            lines += [f"--- {ns}/{name}: {p['status'].get('phase')}", events[-1500:], kubectl("-n", ns, "logs", name, "--tail=25", check=False)[-3000:]]
    raise SystemExit("pods not ready:\n" + kubectl("get", "pods", "-A") + "\n".join(lines))


# ------------------------------------------------------------------ the client
def stubs():
    out = tempfile.mkdtemp()
    sh(sys.executable, "-m", "grpc_tools.protoc", f"-I{ROOT}/api-specs/protobuf", f"--python_out={out}", f"--grpc_python_out={out}",
       *[os.path.join(dp, f) for dp, _, fs in os.walk(f"{ROOT}/api-specs/protobuf/fraud") for f in fs if f.endswith(".proto")])
    sys.path.insert(0, out)
    from fraud.common.v1 import common_pb2
    from fraud.services.v1 import detection_services_pb2, detection_services_pb2_grpc
    return common_pb2, detection_services_pb2, detection_services_pb2_grpc


class Load:
    """Calls ComputeScore all the time: workers on one kept connection each, and one worker on a new connection per call."""

    def __init__(self, pb, ds, dsg, kept_workers=4):
        self.pb, self.ds, self.dsg = pb, ds, dsg
        self.calls, self.lock, self.stop, self.n = [], threading.Lock(), threading.Event(), 0
        self.threads = [threading.Thread(target=self.work, args=(True,), daemon=True) for _ in range(kept_workers)]
        self.threads.append(threading.Thread(target=self.work, args=(False,), daemon=True))

    def payment(self):
        with self.lock:
            self.n += 1
            n = self.n
        t = self.pb.EnrichedTransaction()
        card = f"card-{n % 50}"
        t.core.transaction_id, t.core.card_number_hash, t.core.channel, t.core.market = f"cluster-{n}", card, self.pb.CHANNEL_ECOMMERCE, "IN"
        t.core.received_at.GetCurrentTime()
        t.core.transaction_time.CopyFrom(t.core.received_at)
        t.core.merchant.merchant_id, t.core.merchant.mcc, t.core.merchant.country = "m-1", "5411", "IN"
        t.base_amount.amount_minor, t.base_amount.currency = 90000, "INR"
        t.profile.home_country, t.profile.card_age_days, t.profile.avg_amount_90d_minor, t.profile.stddev_amount_90d_minor = "IN", 900, 100000, 60000
        t.profile.usual_hours.extend(range(24))
        t.core.device_fingerprint_hash, t.ip.ip_hash = f"dev-{card}", f"ip-{card}"
        t.device.fingerprint_match_score = 0.97
        return t

    def work(self, kept):
        target = f"127.0.0.1:{PORTS['risk-scoring']}"
        channel = grpc.insecure_channel(target) if kept else None
        while not self.stop.is_set():
            ch = channel or grpc.insecure_channel(target)
            stub = self.dsg.RiskScoringServiceStub(ch)
            started = time.monotonic()
            try:
                d = stub.ComputeScore(self.ds.ComputeScoreRequest(transaction=self.payment()), timeout=2).decision
                code, parts = "OK", list(d.degraded_components)
            except grpc.RpcError as e:
                code, parts = e.code().name, []
            with self.lock:
                self.calls.append((time.time(), kept, code, time.monotonic() - started, parts))
            if not kept:
                ch.close()
            time.sleep(0.02)
        if channel:
            channel.close()

    def start(self):
        for t in self.threads:
            t.start()

    def finish(self):
        self.stop.set()
        for t in self.threads:
            t.join(timeout=10)

    def window(self, start, end):
        with self.lock:
            calls = [c for c in self.calls if start <= c[0] <= end]
        failed = [c for c in calls if c[2] != "OK"]
        no_rules = [c for c in calls if c[2] == "OK" and "rules" in c[4]]  # rule-engine did not answer
        partial = [c for c in calls if c[2] == "OK" and any(p.startswith("rules:") for p in c[4])]  # it answered; some rules undecided
        lat = sorted(c[3] * 1000 for c in calls if c[2] == "OK")
        return {"calls": len(calls), "new_connection_calls": sum(1 for c in calls if not c[1]), "without_answer": len(failed),
                "codes": sorted({c[2] for c in failed}), "decided_without_rules": len(no_rules), "rules_partial": len(partial),
                "p50_ms": round(statistics.median(lat), 1) if lat else None, "p99_ms": round(lat[int(len(lat) * 0.99) - 1], 1) if len(lat) > 100 else None}


# ------------------------------------------------------------------ the steps
def wait_for(what, check, timeout=300):
    deadline = time.time() + timeout
    while time.time() < deadline:
        if check():
            return
        time.sleep(2)
    raise SystemExit(f"timed out: {what}")


def rollout_status():
    return json.loads(kubectl("-n", "fraud-decision", "get", "rollout", "rule-engine", "-o", "json"))["status"]


def selector(service):
    return json.loads(kubectl("-n", "fraud-decision", "get", "service", service, "-o", "json"))["spec"]["selector"].get("rollouts-pod-template-hash")


def preview_answers(ds, dsg, pb):
    with grpc.insecure_channel(f"127.0.0.1:{PORTS['rule-engine-preview']}") as ch:
        t = pb.EnrichedTransaction()
        t.core.transaction_id, t.core.card_number_hash = "preview-1", "card-preview"
        t.core.received_at.GetCurrentTime()
        r = dsg.RuleEngineServiceStub(ch).Evaluate(ds.EvaluateRequest(transaction=t), timeout=5)
        return r.rule_set_version, r.rules_evaluated


def step(load, name, action, settle=20):
    start = time.time()
    note = action()
    time.sleep(settle)
    result = load.window(start, time.time())
    result["note"] = note
    print(f"{name}: {result}", flush=True)
    return result


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--keep", action="store_true")
    a = p.parse_args()
    d = Delivery()
    pb, ds, dsg = stubs()
    steps, ok = {}, False
    try:
        start_cluster(d)
        rollouts = install_rollouts(d)
        apply(objects(d))
        ready()
        wait_for("rule-engine rollout healthy", lambda: rollout_status().get("phase") == "Healthy")
        load = Load(pb, ds, dsg)
        load.start()
        steps["warm-up"] = step(load, "warm-up", lambda: "first 30 s after start: the JVMs compile, windows miss their 10 ms deadline", settle=30)
        steps["baseline"] = step(load, "baseline", lambda: "no change", settle=20)

        def rolling():
            kubectl("-n", "fraud-decision", "set", "image", "deploy/feature-store", f"feature-store={d.image['registry']}/feature-store:0.1.1")
            kubectl("-n", "fraud-decision", "rollout", "status", "deploy/feature-store", "--timeout=300s")
            return "feature-store 0.1.0 to 0.1.1: new pod ready before the old one stopped"
        steps["release-rolling"] = step(load, "release-rolling", rolling)

        def blue_green():
            active_before = selector("rule-engine")
            kubectl("-n", "fraud-decision", "patch", "rollout", "rule-engine", "--type", "json", "-p",
                    json.dumps([{"op": "replace", "path": "/spec/template/spec/containers/0/image", "value": f"{d.image['registry']}/rule-engine:0.1.1"}]))
            wait_for("preview ready", lambda: rollout_status().get("blueGreen", {}).get("previewSelector") not in (None, active_before)
                     and rollout_status().get("phase") == "Paused" and rollout_status().get("availableReplicas", 0) >= 2, timeout=300)
            preview = selector("rule-engine-preview")
            time.sleep(8)  # endpoints of the preview Service
            version, evaluated = preview_answers(ds, dsg, pb)
            still = selector("rule-engine")
            kubectl("-n", "fraud-decision", "patch", "rollout", "rule-engine", "--subresource", "status", "--type", "merge", "-p", '{"status":{"pauseConditions":null}}')
            wait_for("switch", lambda: selector("rule-engine") == preview, timeout=180)
            return (f"active {active_before} -> preview {preview}; the preview answered rule set {version} ({evaluated} rules) while the active stayed {still}; "
                    f"promoted by the test; the Service now selects {selector('rule-engine')}")
        steps["release-blue-green"] = step(load, "release-blue-green", blue_green, settle=30)
        wait_for("old colour gone", lambda: rollout_status().get("phase") == "Healthy" and len(json.loads(kubectl("-n", "fraud-decision", "get", "pods", "-l", "app=rule-engine", "-o", "json"))["items"]) == 2, timeout=240)

        def kill():
            pod = json.loads(kubectl("-n", "fraud-decision", "get", "pods", "-l", "app=rule-engine", "-o", "json"))["items"][0]["metadata"]["name"]
            kubectl("-n", "fraud-decision", "delete", "pod", pod, "--grace-period=0", "--force", check=False)
            wait_for("replacement ready", lambda: sum(all(c.get("ready") for c in x["status"].get("containerStatuses", [])) for x in
                     json.loads(kubectl("-n", "fraud-decision", "get", "pods", "-l", "app=rule-engine", "-o", "json"))["items"]) == 2, timeout=240)
            return f"{pod} killed without warning; a replacement took calls only after /readyz"
        steps["CH-01"] = step(load, "CH-01", kill)

        policy = next(x for x in docs_of(f"{ROOT}/configs/kubernetes/network-policies/fraud-decision.yaml") if x["metadata"]["name"] == "rule-engine")

        def partition():
            cut = json.loads(json.dumps(policy))
            cut["spec"]["egress"] = [r for r in cut["spec"]["egress"] if not any(t.get("podSelector", {}).get("matchLabels", {}).get("app") == "feature-store" for t in r.get("to", []))]
            apply([cut])
            time.sleep(25)
            apply([policy])
            return "rule-engine egress to feature-store removed from its NetworkPolicy for 25 s, then restored"
        steps["CH-02"] = step(load, "CH-02", partition, settle=15)

        def redis_loss():
            kubectl("-n", "fraud-data", "scale", "deploy/redis-features", "--replicas=0")
            time.sleep(25)
            kubectl("-n", "fraud-data", "scale", "deploy/redis-features", "--replicas=1")
            kubectl("-n", "fraud-data", "rollout", "status", "deploy/redis-features", "--timeout=120s")
            return "Redis stopped for 25 s, then started empty"
        steps["CH-06"] = step(load, "CH-06", redis_loss, settle=15)
        load.finish()
        ok = all(s["without_answer"] == 0 for s in steps.values())
        k8s = json.loads(kubectl("version", "-o", "json"))["serverVersion"]["gitVersion"]
        os.makedirs(os.path.dirname(RESULTS), exist_ok=True)
        rows = {k: f"{v['calls']} calls ({v['new_connection_calls']} on new connections), {v['without_answer']} without an answer"
                   f"{' ' + str(v['codes']) if v['codes'] else ''}, {v['decided_without_rules']} decided without rules, {v['rules_partial']} with some rules undecided, p99 {v['p99_ms']} ms. {v['note']}" for k, v in steps.items()}
        with open(RESULTS, "w") as f:
            json.dump({"measured": datetime.date.today().isoformat(),
                       "host": f"k3s {k8s} in Docker on {platform.system()} {platform.machine()}, one node, Argo Rollouts {rollouts}",
                       "steps": {k: rows[k] for k in steps if not k.startswith("CH-")},
                       "chaos": {k: rows[k] for k in steps if k.startswith("CH-")}, "raw": steps}, f, indent=1)
            f.write("\n")
    finally:
        if not a.keep:
            sh("docker", "rm", "-f", "-v", NAME, check=False)
    if not ok:
        sys.exit("cluster test FAILED: calls without an answer (see above)")
    print("cluster OK: " + ", ".join(steps))


if __name__ == "__main__":
    main()
