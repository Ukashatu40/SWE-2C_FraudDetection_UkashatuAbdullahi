"""Compares the design with the running platform (Day 12). Used by samples/platform/smoke_test.py.

  compare()   every metric that is marked "built" exists in its service, with its labels
  dashboards() starts Prometheus and Grafana with the generated files, asks every panel for data and takes the pictures
"""
import json
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.parse
import urllib.request

import yaml

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from monitoring_lib import Monitoring, alert_groups, recording_rule  # noqa: E402

PROMETHEUS, GRAFANA, HOST = "prom/prometheus:v3.13.7", "grafana/grafana:13.3.3", "host.docker.internal"
ROOT = pathlib.Path(__file__).resolve().parents[2]


def compare(expositions):
    """expositions: {service: text}. Returns (number of metrics found, [what is wrong])."""
    wrong, found = [], 0
    for x in Monitoring(str(ROOT)).catalogue.values():
        if x["state"] != "built" or x["from"] not in expositions:
            continue
        series = re.findall(rf"^{x['name']}(?:\{{(.*)\}})? ", expositions[x["from"]], re.M)
        if not series and not x.get("optional"):
            wrong.append(f"{x['from']} does not expose {x['name']}")
        found += bool(series)
        if series and (missing := set(x["labels"]) - {k for s in series for k in re.findall(r"(\w+)=\"", s)}):
            wrong.append(f"{x['name']} has no label {sorted(missing)}")
    return found, wrong


def ready(url):
    try:
        return bool(urllib.request.urlopen(url, timeout=5).status == 200)
    except OSError:
        return False


def get(url):
    with urllib.request.urlopen(url, timeout=30) as r:
        return json.loads(r.read())


WINDOW = 300  # the longest rate window of a time series panel: before it is full, a rate grows with the history and not with the traffic


def dashboards(targets, free_port, check, history=240, limit=900):
    """targets: {job: port}. The caller makes the traffic. Goes on as soon as every panel has data and the curves show
    history seconds with full rate windows."""
    m, work, containers = Monitoring(str(ROOT)), pathlib.Path(tempfile.mkdtemp(prefix="dashboards-")).resolve(), []
    prom, graf = free_port(), free_port()
    (work / "prometheus.yml").write_text(yaml.safe_dump({
        "global": {"scrape_interval": "5s", "evaluation_interval": "5s"}, "rule_files": ["rules.yml"],
        "scrape_configs": [{"job_name": j, "metrics_path": "/stats/prometheus" if j == "api-gateway" else "/actuator/prometheus", "static_configs": [{"targets": [f"{HOST}:{p}"], "labels": {"instance": f"{j}-0"}}]} for j, p in targets.items()]}))
    rules = [{"name": g["name"], "interval": "5s", "rules": [recording_rule(r) for r in g["rules"]]} for g in m.recording]
    (work / "rules.yml").write_text(yaml.safe_dump({"groups": rules + alert_groups(m, False)["groups"]}, width=100000))
    for folder in ("datasources", "dashboards"):
        (work / "provisioning" / folder).mkdir(parents=True)
    (work / "provisioning/datasources/p.yaml").write_text(yaml.safe_dump({"apiVersion": 1, "datasources": [{"name": "laptop", "uid": "laptop", "type": "prometheus", "access": "proxy", "url": f"http://{HOST}:{prom}", "isDefault": True}]}))
    (work / "provisioning/dashboards/d.yaml").write_text(yaml.safe_dump({"apiVersion": 1, "providers": [{"name": "files", "type": "file", "options": {"path": "/etc/shieldpay/json"}}]}))
    shutil.copytree(ROOT / "configs/grafana", work / "json")
    subprocess.run(["chmod", "-R", "a+rX", str(work)], check=True)

    def run(image, port, inside, mount, *rest):  # not over /etc/grafana: that would hide the grafana.ini of the image
        containers.append(subprocess.run(["docker", "run", "-d", "--rm", "-p", f"127.0.0.1:{port}:{inside}" if image == GRAFANA else f"{port}:{inside}", "--add-host", f"{HOST}:host-gateway", "-v", f"{work}:{mount}:ro", *rest], check=True, capture_output=True, text=True).stdout.strip())

    def ask(query):
        return get(f"http://127.0.0.1:{prom}/api/v1/query?" + urllib.parse.urlencode({"query": query}))["data"]["result"]
    try:
        run(PROMETHEUS, prom, 9090, "/etc/prometheus", PROMETHEUS)
        run(GRAFANA, graf, 3000, "/etc/shieldpay", "-e", "GF_PATHS_PROVISIONING=/etc/shieldpay/provisioning", "-e", "GF_AUTH_ANONYMOUS_ENABLED=true", "-e", "GF_ANALYTICS_REPORTING_ENABLED=false", "-e", "GF_ANALYTICS_CHECK_FOR_UPDATES=false", "-e", "GF_PLUGINS_PREINSTALL_DISABLED=true", GRAFANA)
        built = [(f"{d['uid']}: {p['title']}", p) for d in m.dashboards["dashboards"] for row in d["rows"] for p in row["panels"] if m.state(" + ".join(q["expr"] for q in p["queries"])) == "built"]

        def without_data():
            return [name for name, p in built if not p.get("quiet") and not any(ask(q["expr"]) for q in p["queries"])]

        def length():
            first = ask("min(min_over_time(timestamp(decisions:count:rate5m)[1h:5s]))")
            return time.time() - float(first[0]["value"][1]) if first else 0
        begin = time.monotonic()
        while not ready(f"http://127.0.0.1:{prom}/-/ready") or not ready(f"http://127.0.0.1:{graf}/api/health") or length() < history + WINDOW or without_data():
            if time.monotonic() - begin > limit:
                break
            time.sleep(3)
        check("Prometheus reads all services", len(ask("up == 1")) == len(targets), [r["metric"]["job"] for r in ask("up == 0")])
        empty = without_data()
        check("every panel of a built service has data", not empty, f"{len(built)} panels, empty: {empty}")
        failed = [r for g in get(f"http://127.0.0.1:{prom}/api/v1/rules")["data"]["groups"] for r in g["rules"] if r["health"] != "ok"]
        check("every rule can be calculated", not failed, [(r["name"], r.get("lastError")) for r in failed[:3]])
        loud = sorted({r["metric"]["alertname"] for r in ask('ALERTS{alertstate="firing",severity=~"P1|P2"}')})
        print(f"info  P1 and P2 alerts that fire on the laptop: {loud}")
        for what, query in (  # what the pictures alone do not explain
                ("answers of ingestion at the gateway, 10 min", 'sum by (envoy_response_code) (increase(envoy_cluster_upstream_rq{envoy_cluster_name="transaction-ingestion"}[10m]))'),
                ("errors of the guard, 10 min", 'sum(increase(envoy_cluster_ext_authz_error{envoy_cluster_name="transaction-ingestion"}[10m]))'),
                ("results of ingestion, 10 min", 'sum by (result) (increase(submission_seconds_count[10m]))'),
                ("model scores up to 200, 600, 800 points and all, 10 min", 'sum by (version, mode, le) (increase(model_score_points_bucket[10m]))')):
            print(f"info  {what}: " + ", ".join(f"{'/'.join(v for k, v in sorted(r['metric'].items()))} {float(r['value'][1]):.0f}" for r in ask(query)))
        out = ROOT / "docs/12-observability/pictures"
        out.mkdir(exist_ok=True)
        r = subprocess.run(["node", str(ROOT / "samples/monitoring/pictures.mjs"), f"http://127.0.0.1:{graf}", str(out), str(history), *(d["uid"] for d in m.dashboards["dashboards"])], capture_output=True, text=True, cwd=ROOT)
        check("Grafana shows the four dashboards without an error", r.returncode == 0, (r.stdout + r.stderr)[-600:])
    finally:
        for c in containers:
            subprocess.run(["docker", "rm", "-f", c], capture_output=True)
        shutil.rmtree(work, ignore_errors=True)
