"""Builds and tests the images of the built services (Day 14). Usage (repository root):

    python samples/delivery/image_test.py --build                 all services: build, check, start, scan; writes the results
    python samples/delivery/image_test.py --service rule-engine   one service, image already built
    python samples/delivery/image_test.py --image fraud/x:sha --service x   the CI form: one image, no results file

Per image [PDF p.16, A4.1]:
  1. size: compressed (what a registry stores and a node downloads) below the limit of configs/delivery/services.yaml;
     the unpacked size is recorded next to it
  2. user 1000, the OCI labels (version, commit, build date), the ports of the service, no shell
  3. start read-only with an in-memory /tmp and its real dependencies (Redis, PostgreSQL, Kafka, Neo4j on a private
     network); /healthz and /readyz answer 200 and the Docker health check turns healthy. Start time and memory are kept
  4. a gRPC call with an empty request to the main method: any answer but UNKNOWN, INTERNAL, UNIMPLEMENTED or DATA_LOSS
     shows the classes that a trimmed jar lost would be found (ADR-027); files under /app that user 1000 cannot read fail
  5. lint of the Dockerfile (hadolint), scan (trivy: CRITICAL and HIGH with a fix), SBOM (syft): counts are kept
Results: samples/delivery/results/images.json, MEASURED on this laptop; docs/11-infrastructure/images.md shows them.
"""
import argparse
import base64
import datetime
import json
import os
import platform
import secrets
import shutil
import subprocess
import sys
import tarfile
import tempfile
import time
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from delivery_lib import Delivery  # noqa: E402

RESULTS = "samples/delivery/results/images.json"
NET = "swe2c-img-net"
LABELS = ("org.opencontainers.image.version", "org.opencontainers.image.revision", "org.opencontainers.image.created")


def sh(*args, check=True, capture=True, stdin=None):
    r = subprocess.run(args, check=False, text=True, capture_output=capture, stdin=stdin)
    if check and r.returncode:
        raise SystemExit(f"{' '.join(args[:6])}: {r.stderr.strip()[-800:]}")
    return r.stdout.strip() if capture else ""


def piped_bytes(producer, *filters):
    """Bytes at the end of a pipe, without holding them in memory."""
    first = subprocess.Popen(producer, stdout=subprocess.PIPE)
    last = first
    for f in filters:
        last = subprocess.Popen(f, stdin=last.stdout, stdout=subprocess.PIPE)
    count = 0
    while chunk := last.stdout.read(1 << 20):
        count += len(chunk)
    first.wait()
    last.wait()
    return count


def build(name, tag):
    created = datetime.datetime.now(datetime.UTC).strftime("%Y-%m-%dT%H:%M:%SZ")
    revision = sh("git", "rev-parse", "HEAD")
    start = time.monotonic()
    sh("docker", "build", "-q", "-f", f"samples/platform/{name}/Dockerfile", "--build-arg", f"VERSION={revision[:12]}", "--build-arg", f"REVISION={revision}",
       "--build-arg", f"CREATED={created}", "--build-arg", "SOURCE=local", "-t", tag, ".")
    return round(time.monotonic() - start)


class Dependencies:
    """Stores on a private network, started when a service needs them and stopped at the end."""

    def __init__(self):
        self.started, self.password = [], secrets.token_hex(10)
        self.keys = tempfile.mkdtemp(prefix="swe2c-keys-")
        os.chmod(self.keys, 0o755)
        for name in ("card", "person"):  # in the cluster the Vault agent writes these files
            path = os.path.join(self.keys, f"{name}.json")
            with open(path, "w") as f:
                json.dump({"current": 1, "keys": {"1": base64.b64encode(secrets.token_bytes(32)).decode()}}, f)
            os.chmod(path, 0o644)
        sh("docker", "network", "create", NET, check=False)

    def need(self, store):
        if store in self.started:
            return
        run = {
            "redis": ["redis:8"],
            "postgres": ["-e", "POSTGRES_USER=ingestion", "-e", f"POSTGRES_PASSWORD={self.password}", "postgres:17-alpine"],
            "kafka": [*(x for k, v in {"NODE_ID": 1, "PROCESS_ROLES": "broker,controller", "LISTENERS": "PLAINTEXT://:9092,CONTROLLER://:9093", "ADVERTISED_LISTENERS": "PLAINTEXT://kafka:9092",
                                       "CONTROLLER_LISTENER_NAMES": "CONTROLLER", "LISTENER_SECURITY_PROTOCOL_MAP": "PLAINTEXT:PLAINTEXT,CONTROLLER:PLAINTEXT", "CONTROLLER_QUORUM_VOTERS": "1@localhost:9093",
                                       "OFFSETS_TOPIC_REPLICATION_FACTOR": 1, "AUTO_CREATE_TOPICS_ENABLE": "true"}.items() for x in ("-e", f"KAFKA_{k}={v}")), "apache/kafka:3.9.1"],
            "neo4j": ["-e", f"NEO4J_AUTH=neo4j/{self.password}", "-e", "NEO4J_server_memory_heap_max__size=1G", "-e", "NEO4J_server_memory_pagecache_size=256M", "swe2c-neo4j"],
        }[store]
        ready = {"redis": "Ready to accept connections", "postgres": "PostgreSQL init process complete", "kafka": "Kafka Server started", "neo4j": "Started."}[store]
        if store == "neo4j":
            subprocess.run(["samples/platform/neo4j/build.sh"], check=True)
        sh("docker", "run", "-d", "--rm", "--name", f"swe2c-img-{store}", "--network", NET, "--network-alias", store, *run)
        self.started.append(store)
        deadline = time.monotonic() + 180
        while ready not in subprocess.run(["docker", "logs", f"swe2c-img-{store}"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True).stdout:
            if time.monotonic() > deadline:
                raise SystemExit(f"{store} did not start")
            time.sleep(1)
        if store == "postgres":  # the init process restarts the server once
            time.sleep(3)

    def env(self, name):
        """What the service needs here; in the cluster the same names come from its ConfigMap and Vault."""
        e = {
            "feature-store": {"REDIS_URI": "redis://redis:6379"},
            "gateway-guard": {"REDIS_URI": "redis://redis:6379", "OPENAPI_FILE": "/app/api-specs/openapi/fraud-api.v1.yaml"},
            "transaction-ingestion": {"KAFKA_SERVERS": "kafka:9092", "KEY_DIR": "/vault/secrets", "POSTGRES_URI": "jdbc:postgresql://postgres:5432/ingestion", "POSTGRES_PASSWORD": self.password,
                                      "RISK_SCORING_TARGET": "localhost:1", "CUSTOMER_PROFILE_TARGET": "localhost:1"},
            "graph-analysis": {"NEO4J_URI": "bolt://neo4j:7687", "NEO4J_PASSWORD": self.password, "KAFKA_SERVERS": "kafka:9092", "ARCHIVE_DIR": "/tmp/archive"},
        }.get(name, {})
        for store in {"feature-store": ["redis"], "gateway-guard": ["redis"], "transaction-ingestion": ["postgres", "kafka"], "graph-analysis": ["kafka", "neo4j"]}.get(name, []):
            self.need(store)
        return e

    def stop(self):
        for store in self.started:
            sh("docker", "rm", "-f", f"swe2c-img-{store}", check=False)
        sh("docker", "network", "rm", NET, check=False)
        shutil.rmtree(self.keys, ignore_errors=True)


class Counted:
    """A pipe that counts the bytes read through it."""

    def __init__(self, stream):
        self.stream, self.count = stream, 0

    def read(self, n=-1):
        data = self.stream.read(n)
        self.count += len(data)
        return data


def unpacked(cid, uid):
    """Size of the container file system, and the application files the service user cannot read (a rewritten jar once had mode 600)."""
    proc = subprocess.Popen(["docker", "export", cid], stdout=subprocess.PIPE)
    stream = Counted(proc.stdout)
    unreadable = []
    with tarfile.open(fileobj=stream, mode="r|") as tar:
        for m in tar:
            if m.name.startswith("app/") and m.isfile() and not (m.mode & 0o004 or (m.uid == uid and m.mode & 0o400)):
                unreadable.append(m.name)
    proc.wait()
    return stream.count, unreadable


# One call per gRPC API with an empty message (valid for every message type). An answer, even INVALID_ARGUMENT, proves that the
# request and response classes are in the image after TrimJars --shrink; these codes mean the service broke on the call.
PROBES = {
    "gateway-guard": "/envoy.service.auth.v3.Authorization/Check",
    "transaction-ingestion": "/fraud.services.v1.TransactionIngestionService/SubmitTransaction",
    "risk-scoring": "/fraud.services.v1.RiskScoringService/ComputeScore",
    "rule-engine": "/fraud.services.v1.RuleEngineService/Evaluate",
    "anomaly-detection": "/fraud.services.v1.AnomalyDetectionService/Score",
    "graph-analysis": "/fraud.services.v1.GraphAnalysisService/AnalyseRelationships",
    "feature-store": "/fraud.services.v1.FeatureStoreService/GetFeatures",
}
BROKEN = {"UNKNOWN", "INTERNAL", "UNIMPLEMENTED", "DATA_LOSS"}


def probe(port, method):
    import grpc  # only this test needs it
    with grpc.insecure_channel(f"127.0.0.1:{port}") as channel:
        call = channel.unary_unary(method, request_serializer=lambda b: b, response_deserializer=lambda b: b)
        try:
            call(b"", timeout=10)
            return "OK"
        except grpc.RpcError as e:
            return e.code().name


def get(url):
    try:
        with urllib.request.urlopen(url, timeout=2) as r:
            return r.status
    except Exception:  # noqa: BLE001 - any failure is "not yet"
        return None


def check_image(d, name, tag, deps, errors):
    info = json.loads(sh("docker", "image", "inspect", tag))[0]
    cfg = info["Config"]
    out = {}
    if cfg.get("User") != f"{d.image['user']}:{d.image['user']}":
        errors.append(f"{name}: runs as '{cfg.get('User')}', not as {d.image['user']}")
    missing = [k for k in LABELS if not (cfg.get("Labels") or {}).get(k) or cfg["Labels"][k] == "unknown"]
    if missing:
        errors.append(f"{name}: labels missing: {missing}")
    ports = {int(p.split("/")[0]) for p in cfg.get("ExposedPorts", {})}
    if ports != set(d.ports(name).values()):
        errors.append(f"{name}: exposes {sorted(ports)}, the service has {sorted(d.ports(name).values())}")
    if subprocess.run(["docker", "run", "--rm", "--entrypoint", "/bin/sh", tag, "-c", "true"], capture_output=True).returncode == 0:
        errors.append(f"{name}: has a shell")
    out["compressed_mb"] = round(piped_bytes(["docker", "save", tag], ["gzip", "-6"]) / 1e6, 1)
    cid = sh("docker", "create", tag)
    size, unreadable = unpacked(cid, int(d.image["user"]))
    sh("docker", "rm", cid)
    out["unpacked_mb"] = round(size / 1e6, 1)
    if unreadable:
        errors.append(f"{name}: user {d.image['user']} cannot read {len(unreadable)} files of the application, e.g. {unreadable[:3]}")
    if out["compressed_mb"] >= d.image["size_limit_mb"]:
        errors.append(f"{name}: {out['compressed_mb']} MB compressed, the limit is {d.image['size_limit_mb']} MB [PDF p.16]")
    # start
    env = deps.env(name)
    run = ["docker", "run", "-d", "--name", f"swe2c-img-{name}", "--network", NET, "--read-only", "--tmpfs", "/tmp:rw,noexec,nosuid,size=64m,mode=1777", "-p", "127.0.0.1::8080", "--memory", "1g"]
    if name in PROBES:
        run += ["-p", f"127.0.0.1::{d.ports(name)['grpc']}"]
    if name == "transaction-ingestion":
        run += ["-v", f"{deps.keys}:/vault/secrets:ro"]
    for k, v in env.items():
        run += ["-e", f"{k}={v}"]
    sh("docker", "rm", "-f", f"swe2c-img-{name}", check=False)
    started = time.monotonic()
    cid = sh(*run, tag)
    try:
        port = sh("docker", "port", cid, "8080").splitlines()[0].rsplit(":", 1)[1]
        while not (get(f"http://127.0.0.1:{port}/readyz") == 200 and get(f"http://127.0.0.1:{port}/healthz") == 200):
            if sh("docker", "inspect", "-f", "{{.State.Running}}", cid) != "true" or time.monotonic() - started > 240:
                errors.append(f"{name}: not ready read-only: " + subprocess.run(["docker", "logs", "--tail", "15", cid], capture_output=True, text=True).stdout[-1500:])
                return out
            time.sleep(0.5)
        out["ready_s"] = round(time.monotonic() - started, 1)
        while (health := sh("docker", "inspect", "-f", "{{.State.Health.Status}}", cid)) == "starting" and time.monotonic() - started < 300:
            time.sleep(2)
        if health != "healthy":
            errors.append(f"{name}: Docker health check says {health}")
        if name in PROBES:
            grpc_port = sh("docker", "port", cid, str(d.ports(name)["grpc"])).splitlines()[0].rsplit(":", 1)[1]
            out["grpc_probe"] = probe(grpc_port, PROBES[name])
            if out["grpc_probe"] in BROKEN:
                errors.append(f"{name}: {PROBES[name]} answered {out['grpc_probe']}: " + subprocess.run(["docker", "logs", "--tail", "20", cid], capture_output=True, text=True).stdout[-1500:])
        time.sleep(5)
        stats = sh("docker", "stats", "--no-stream", "--format", "{{.MemUsage}}", cid).split("/")[0].strip()
        out["memory_mib"] = round(float(stats[:-3]) * (1024 if stats.endswith("GiB") else 1), 0)
        # Everything the image writes is JSON (configs/observability/logging.yaml). A JVM or a native library that writes
        # its own warning breaks the log pipeline; such lines were found on Linux only (native access, ONNX Runtime).
        lines = subprocess.run(["docker", "logs", cid], capture_output=True, text=True)
        foreign = [x for x in (lines.stdout + lines.stderr).splitlines() if x.strip() and not is_json_object(x)]
        if foreign:
            errors.append(f"{name}: {len(foreign)} log lines are not JSON, first: {foreign[0][:200]}")
    finally:
        sh("docker", "rm", "-f", cid, check=False)
    return out


def is_json_object(line):
    try:
        return isinstance(json.loads(line), dict)
    except ValueError:
        return False


def scans(d, name, tag, errors):
    t = d.pipeline["tools"]
    version = lambda tool: t[tool].split()[-1]  # noqa: E731
    out = {}
    with open(f"samples/platform/{name}/Dockerfile") as f:
        lint = subprocess.run(["docker", "run", "--rm", "-i", f"hadolint/hadolint:v{version('dockerfile_lint')}", "hadolint", "-"], stdin=f, capture_output=True, text=True)
    out["hadolint"] = lint.stdout.strip().splitlines()
    if lint.returncode:
        errors.append(f"{name}: hadolint: {lint.stdout.strip()[:400]}")
    # Both tools read one saved copy: reading the image through the Docker socket took longer than trivy's 5 minutes on a loaded laptop.
    with tempfile.TemporaryDirectory() as tmp:
        sh("docker", "save", "-o", f"{tmp}/image.tar", tag)
        mount = ["-v", f"{tmp}:/in:ro"]
        report = json.loads(sh("docker", "run", "--rm", *mount, "-v", "swe2c-trivy-cache:/root/.cache/trivy", f"aquasec/trivy:{version('image_scan')}", "image", "--quiet",
                               "--timeout", "20m", "--format", "json", "--severity", "CRITICAL,HIGH", "--ignore-unfixed", "--input", "/in/image.tar"))
        sbom = json.loads(sh("docker", "run", "--rm", *mount, f"anchore/syft:v{version('sbom')}", "docker-archive:/in/image.tar", "-o", "spdx-json", "-q"))
    out["findings"] = [{"id": v["VulnerabilityID"], "package": v["PkgName"], "severity": v["Severity"], "fixed": v.get("FixedVersion")}
                       for r in report.get("Results", []) for v in r.get("Vulnerabilities") or []]
    out["sbom_packages"] = len(sbom.get("packages", []))
    return out


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--build", action="store_true")
    p.add_argument("--service", action="append")
    p.add_argument("--image")
    a = p.parse_args()
    d = Delivery()
    names = a.service or d.built()
    errors, results, deps = [], {}, Dependencies()
    try:
        for name in names:
            tag = a.image or f"swe2c/{name}:test"
            r = {}
            if a.build:
                r["build_s"] = build(name, tag)
            r.update(check_image(d, name, tag, deps, errors))
            if not a.image:
                r.update(scans(d, name, tag, errors))
            results[name] = r
            print(f"{name}: {r.get('compressed_mb')} MB compressed, {r.get('unpacked_mb')} MB unpacked, ready {r.get('ready_s')} s, {r.get('memory_mib')} MiB, "
                  f"{len(r.get('findings', []))} findings, {r.get('sbom_packages')} packages", flush=True)
    finally:
        deps.stop()
    if not a.image:  # a run of some services replaces only their entries
        earlier = {}
        if set(names) != set(d.built()) and os.path.exists(RESULTS):
            with open(RESULTS) as f:
                earlier = json.load(f)["images"]
        os.makedirs(os.path.dirname(RESULTS), exist_ok=True)
        with open(RESULTS, "w") as f:
            json.dump({"measured": datetime.date.today().isoformat(), "host": f"{platform.system()} {platform.machine()}, Docker {sh('docker', 'version', '--format', '{{.Server.Version}}')}",
                       "note": "MEASURED on a laptop under other load; start time and memory change with the load",
                       "images": {n: results.get(n, earlier.get(n)) for n in d.built() if n in results or n in earlier}}, f, indent=1)
            f.write("\n")
    if errors:
        sys.exit("\n".join(errors))
    print(f"images OK: {len(names)}")


if __name__ == "__main__":
    main()
