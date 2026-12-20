"""Smoke test of the services as separate processes with real Redis, Kafka and Neo4j. Started by smoke.sh."""
import os
import pathlib
import random
import secrets
import socket
import statistics
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

import grpc
from kafka import KafkaProducer

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
stubs = tempfile.mkdtemp()
subprocess.run([sys.executable, "-m", "grpc_tools.protoc", f"-I{ROOT / 'api-specs/protobuf'}", f"--python_out={stubs}", f"--grpc_python_out={stubs}",
                *map(str, (ROOT / "api-specs/protobuf/fraud").rglob("*.proto"))], check=True)
sys.path.insert(0, stubs)
from fraud.common.v1 import common_pb2 as pb  # noqa: E402
from fraud.events.v1 import case_events_pb2 as ce, transaction_events_pb2 as te  # noqa: E402
from fraud.services.v1 import detection_services_pb2 as ds, detection_services_pb2_grpc as dsg  # noqa: E402

processes, logs, containers = {}, {}, []


ports = iter(random.sample(range(20000, 30000), 500))  # below the range that systems use for outgoing connections


def free_port():
    for port in ports:
        with socket.socket() as s:
            try:
                s.bind(("0.0.0.0", port))
                return port
            except OSError:
                continue
    raise SystemExit("no free port")


def start(name, **env):
    http, rpc = free_port(), free_port()
    logs[name] = open(pathlib.Path(stubs) / f"{name}.log", "w+")
    processes[name] = subprocess.Popen([os.environ["JAVA"], "-jar", str(next((HERE / name / "target").glob(f"{name}-*.jar")))],
                                       env={**os.environ, "HTTP_PORT": str(http), "GRPC_PORT": str(rpc), "CONFIG_DIR": str(ROOT / "configs"), "MODEL_DIR": str(HERE / "models"), **env}, stdout=logs[name], stderr=subprocess.STDOUT)
    return http, rpc


def wait_ready(name, port):
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        if processes[name].poll() is not None:
            break
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{port}/actuator/health/readiness", timeout=2) as r:
                if r.status == 200:
                    return
        except (urllib.error.URLError, OSError):
            time.sleep(0.2)
    logs[name].seek(0)
    sys.exit(f"{name} did not become ready:\n{logs[name].read()[-3000:]}")


run_id = int(time.time())


def tx(n, card, country="IN", channel=pb.CHANNEL_POS, rupees=500):
    t = pb.EnrichedTransaction()
    t.core.transaction_id, t.core.card_number_hash, t.core.channel, t.core.market = f"{run_id}-{card}-{n}", f"{run_id}-{card}", channel, "IN"
    t.core.received_at.FromMilliseconds(run_id * 1000 + n * 1000)
    t.core.transaction_time.CopyFrom(t.core.received_at)
    t.core.merchant.merchant_id, t.core.merchant.mcc, t.core.merchant.country = "m-1", "5411", country
    t.base_amount.amount_minor, t.base_amount.currency = rupees * 100, "INR"
    return t


def enriched(n, card, takeover=False, rupees=900):
    """A payment with everything ingestion adds. A takeover is a large one from a new device behind a VPN."""
    t = tx(n, card, channel=pb.CHANNEL_ECOMMERCE, rupees=90000 if takeover else rupees)
    t.profile.home_country, t.profile.card_age_days, t.profile.avg_amount_90d_minor, t.profile.stddev_amount_90d_minor = "IN", 900, 100000, 60000
    t.profile.usual_hours.extend(range(24))
    t.core.device_fingerprint_hash, t.ip.ip_hash, t.profile.customer_hash, t.profile.account_hash = f"dev-{card}", f"ip-{card}", f"cust-{card}", f"acct-{card}"
    t.device.is_new_device, t.device.fingerprint_match_score, t.ip.is_vpn = takeover, 0.3 if takeover else 0.97, takeover
    if takeover:
        t.core.merchant.mcc = "5732"
    return t


def check(what, ok, detail=""):
    print(f"{'ok  ' if ok else 'FAIL'}  {what}" + (f"  {detail}" if detail else ""))
    if not ok:
        raise SystemExit(1)


def docker(*command):
    return subprocess.run(["docker", *command], check=True, capture_output=True, text=True).stdout.strip()


def container(image, port, ready, *options):
    """Start a container, wait for a line in its log, return its address."""
    name = docker("run", "-d", "--rm", *options, image)
    containers.append(name)
    deadline = time.monotonic() + 120
    while True:
        out = subprocess.run(["docker", "logs", name], capture_output=True, text=True)
        if ready in out.stdout + out.stderr:
            return docker("port", name, str(port)).split()[0]
        if time.monotonic() > deadline:
            raise SystemExit(f"{image} did not start")
        time.sleep(0.2)


try:
    subprocess.run([HERE / "neo4j/build.sh"], check=True)
    neo4j_password, kafka_port = secrets.token_hex(10), free_port()
    address = container("redis:8", 6379, "Ready to accept connections", "-p", "127.0.0.1::6379")
    neo4j = container("swe2c-neo4j", 7687, "Started.", "-p", "127.0.0.1::7687", "-e", f"NEO4J_AUTH=neo4j/{neo4j_password}", "-e", "NEO4J_server_memory_heap_max__size=1G", "-e", "NEO4J_server_memory_pagecache_size=256M")
    broker = {"NODE_ID": 1, "PROCESS_ROLES": "broker,controller", "LISTENERS": "PLAINTEXT://:9092,CONTROLLER://:9093", "ADVERTISED_LISTENERS": f"PLAINTEXT://localhost:{kafka_port}", "CONTROLLER_LISTENER_NAMES": "CONTROLLER",
              "LISTENER_SECURITY_PROTOCOL_MAP": "PLAINTEXT:PLAINTEXT,CONTROLLER:PLAINTEXT", "CONTROLLER_QUORUM_VOTERS": "1@localhost:9093", "OFFSETS_TOPIC_REPLICATION_FACTOR": 1}
    container("apache/kafka:3.9.1", 9092, "Kafka Server started", "-p", f"127.0.0.1:{kafka_port}:9092", *(x for k, v in broker.items() for x in ("-e", f"KAFKA_{k}={v}")))
    events = KafkaProducer(bootstrap_servers=f"localhost:{kafka_port}")
    topics = ("fraud.transactions.enriched", "fraud.profiles.updates", "fraud.cases.events")
    for topic in topics:
        events.partitions_for(topic)  # creates it
    fs_http, fs_rpc = start("feature-store", REDIS_URI=f"redis://{address}")
    re_http, re_rpc = start("rule-engine", FEATURE_STORE_TARGET=f"localhost:{fs_rpc}")
    ad_http, ad_rpc = start("anomaly-detection", FEATURE_STORE_TARGET=f"localhost:{fs_rpc}")
    ga_http, ga_rpc = start("graph-analysis", NEO4J_URI=f"bolt://{neo4j}", NEO4J_PASSWORD=neo4j_password, KAFKA_SERVERS=f"localhost:{kafka_port}", ARCHIVE_DIR=stubs)
    rs_http, rs_rpc = start("risk-scoring", RULE_ENGINE_TARGET=f"localhost:{re_rpc}", ANOMALY_DETECTION_TARGET=f"localhost:{ad_rpc}", GRAPH_ANALYSIS_TARGET=f"localhost:{ga_rpc}")
    for name, port in (("feature-store", fs_http), ("rule-engine", re_http), ("anomaly-detection", ad_http), ("graph-analysis", ga_http), ("risk-scoring", rs_http)):
        wait_ready(name, port)
    engine = dsg.RuleEngineServiceStub(grpc.insecure_channel(f"localhost:{re_rpc}"))
    models = dsg.AnomalyDetectionServiceStub(grpc.insecure_channel(f"localhost:{ad_rpc}"))
    scoring = dsg.RiskScoringServiceStub(grpc.insecure_channel(f"localhost:{rs_rpc}"))
    graph = dsg.GraphAnalysisServiceStub(grpc.insecure_channel(f"localhost:{ga_rpc}"))

    def analyse_once(t):
        return graph.AnalyseRelationships(ds.AnalyseRelationshipsRequest(transaction=t), timeout=5)

    def analyse(t):
        """Repeat a lookup that took longer than the 30 ms the service allows itself."""
        for _ in range(20):
            try:
                return analyse_once(t)
            except grpc.RpcError as e:
                if e.code() != grpc.StatusCode.UNAVAILABLE:
                    raise
        raise SystemExit("the graph keeps missing its deadline")

    def publish(t):
        events.send("fraud.transactions.enriched", key=t.core.card_number_hash.encode(), value=te.EnrichedTransactionEvent(transaction=t).SerializeToString())

    def evaluate(t):
        return engine.Evaluate(ds.EvaluateRequest(transaction=t), timeout=5)

    def settled(t):
        """Repeat a call that missed the 10 ms deadline of feature-store. Recording is idempotent, so the answer stays the same."""
        for _ in range(20):
            r = evaluate(t)
            if not r.degraded:
                return r
        raise SystemExit("feature-store keeps missing its deadline")

    def decide(t):
        return scoring.ComputeScore(ds.ComputeScoreRequest(transaction=t), timeout=5).decision

    def complete(t):
        """Repeat a decision that missed a deadline, for slow test machines."""
        for _ in range(20):
            d = decide(t)
            if not d.degraded:
                return d
        raise SystemExit(f"decisions stay degraded: {d.degraded_components}")

    def metrics_of(port):
        with urllib.request.urlopen(f"http://127.0.0.1:{port}/actuator/prometheus") as r:
            return r.read().decode()

    def measure(name, call, n=5000):
        took, unanswered = [], 0
        for i in range(n):
            t = enriched(i % 60, f"load-{i % 800}")
            begin = time.perf_counter()
            try:
                call(t)
            except grpc.RpcError as e:
                if e.code() != grpc.StatusCode.UNAVAILABLE:
                    raise
                unanswered += 1  # the caller would use its fallback; the time counts
            took.append((time.perf_counter() - begin) * 1000)
        q = statistics.quantiles(took, n=1000)
        print(f"info  MEASURED, one caller, {n} calls, laptop: {name} p50 {q[499]:.2f} ms, p99 {q[989]:.2f} ms, p99.9 {q[998]:.2f} ms; unanswered {unanswered}")
        limit = 10 if os.environ.get("CI") else 1  # percent; the shared machines of GitHub are slower and have neighbours
        check(f"{name}: at most {limit}% of the calls are unanswered", unanswered <= n * limit / 100, f"{unanswered} of {n}")

    def ids(r):
        return [x.rule_id for x in r.results]

    for i in range(3000):  # let the JVMs compile the hot path
        evaluate(tx(i, f"warm-{i % 500}", channel=pb.CHANNEL_ECOMMERCE if i % 2 else pb.CHANNEL_POS))
        decide(enriched(i, f"warm-{i % 500}"))
    for i in range(800):  # something to find for the measurements below
        publish(enriched(1, f"load-{i}"))
    events.flush()

    burst = [settled(tx(i, "burst")) for i in range(7)]
    check("the sixth transaction in ten minutes triggers VEL-001, the fifth does not", [ids(r) for r in burst] == [[]] * 5 + [["VEL-001"]] * 2, str([ids(r) for r in burst]))
    check("a repeated transaction is not counted twice", ids(settled(tx(4, "burst"))) == [])
    atm = [settled(tx(i, "cosmos", country, pb.CHANNEL_ATM)) for i, country in enumerate(["IN", "TH", "GB"])]
    check("a third ATM country within an hour is blocked", [r.block_requested for r in atm] == [False, False, True] and atm[2].short_circuited)

    took, evals, degraded = [], [], 0
    for i in range(5000):
        t = tx(i % 60, f"load-{i % 800}", channel=pb.CHANNEL_ECOMMERCE if i % 2 else pb.CHANNEL_POS)
        begin = time.perf_counter()
        r = evaluate(t)
        took.append((time.perf_counter() - begin) * 1000)
        evals.append(r.total_eval_micros)
        degraded += r.degraded
    q, e = statistics.quantiles(took, n=1000), statistics.quantiles(evals, n=1000)
    print(f"info  MEASURED, one caller, 5000 calls, laptop: Evaluate p50 {q[499]:.2f} ms, p99 {q[989]:.2f} ms, p99.9 {q[998]:.2f} ms; rules only p50 {e[499]:.0f} us, p99 {e[989]:.0f} us; degraded {degraded}")

    measure("anomaly-detection Score", lambda t: models.Score(ds.ScoreRequest(transaction=t), timeout=5))
    inference = statistics.quantiles([models.Score(ds.ScoreRequest(transaction=enriched(i % 60, f"load-{i % 800}")), timeout=5).inference_micros for i in range(3000)], n=1000)
    print(f"info  MEASURED: models and SHAP values only p50 {inference[499]:.0f} us, p99 {inference[989]:.0f} us")
    measure("graph-analysis AnalyseRelationships", analyse_once)
    missing, degraded, begin = {}, [], time.monotonic()

    def decide_and_note(t):
        d = decide(t)
        if d.degraded:
            degraded.append(round(time.monotonic() - begin, 1))
        for c in d.degraded_components:
            missing[c] = missing.get(c, 0) + 1

    measure("risk-scoring ComputeScore", decide_and_note)
    limit = 10 if os.environ.get("CI") else 2  # percent
    check(f"at most {limit}% of the decisions are degraded", len(degraded) <= 50 * limit, f"{len(degraded)} of 5000 {missing}, between second {degraded[0] if degraded else 0} and {degraded[-1] if degraded else 0}")

    good, bad = complete(enriched(1, "good")), complete(enriched(1, "victim", takeover=True))
    check("an ordinary payment is approved", good.action == pb.DECISION_ACTION_AUTO_APPROVE, f"score {good.risk_score}")
    check("an account takeover is declined and explained", bad.action == pb.DECISION_ACTION_AUTO_DECLINE and len(bad.top_features) == 5 and bad.model_version != "", bad.explanation_text)
    check("the challenger runs in shadow", 'mode="shadow"' in metrics_of(ad_http))

    stolen = [enriched(1, f"robbed-{i}") for i in (1, 2)]
    for t in stolen:
        t.core.device_fingerprint_hash = f"thief-{run_id}"
    check("an unknown device says nothing", not analyse(stolen[1]).HasField("hops_to_known_fraud"))
    publish(stolen[0])
    events.flush()
    case = ce.CaseEvent(event_type=ce.CASE_EVENT_TYPE_RESOLVED, disposition=ce.CASE_DISPOSITION_CONFIRMED_FRAUD, card_number_hash=stolen[0].core.card_number_hash)
    case.header.occurred_at.GetCurrentTime()
    case.fraud_entities.add(type="Device", ref_hash=f"thief-{run_id}")
    events.send("fraud.cases.events", value=case.SerializeToString())
    events.flush()
    begin = time.monotonic()
    while not (analyse(stolen[1]).HasField("hops_to_known_fraud") and analyse(enriched(2, "robbed-1")).card_used_by_fraudster_before):
        if time.monotonic() - begin > 30:
            raise SystemExit("the events did not reach the graph")
        time.sleep(0.05)
    print(f"info  payment and label were in the graph after {time.monotonic() - begin:.1f} s")
    found = complete(stolen[1])
    check("after the case is closed, the next card on that device is one step from fraud", found.hops_to_known_fraud == 1 and found.risk_score > good.risk_score, found.explanation_text)
    before = analyse(enriched(2, "robbed-1"))
    check("the victim is not suspected, and the card is marked for replacement", before.graph_score == 0 and before.card_used_by_fraudster_before)

    metrics = metrics_of(re_http)
    check("every rule has its own metric", 'rule_evaluation_seconds_bucket{' in metrics and 'rule="VEL-001"' in metrics and 'mode="shadow"' in metrics)

    processes["graph-analysis"].terminate()
    processes["graph-analysis"].wait(30)
    d = decide(enriched(2, "good"))
    check("without graph-analysis there is still a decision, marked degraded", "graph" in d.degraded_components and d.action == pb.DECISION_ACTION_AUTO_APPROVE, f"score {d.risk_score}, margin {d.safety_margin_applied}")

    processes["anomaly-detection"].terminate()
    processes["anomaly-detection"].wait(30)
    d = decide(enriched(2, "good"))
    check("without anomaly-detection there is still a decision, marked degraded", "ml" in d.degraded_components and d.risk_score < 1000, f"score {d.risk_score}")
    # It opens when half of the calls of the last 10 seconds failed, so the good calls from before have to leave the window.
    begin, opened = time.monotonic(), False
    while not opened and time.monotonic() - begin < 30:
        for i in range(50):
            decide(enriched(i, "breaker"))
        state = metrics_of(rs_http)
        opened = 'circuit_breaker_open{call="Score"} 1.0' in state and 'reason="CIRCUIT_OPEN"' in state
    check("the circuit to anomaly-detection opens", opened, f"after {time.monotonic() - begin:.1f} s")

    processes["feature-store"].terminate()
    processes["feature-store"].wait(30)
    r = evaluate(tx(8, "burst"))
    check("without feature-store the engine still answers, marked degraded", r.degraded and "txn_count_10m" in r.missing_features and ids(r) == [])
    lost = tx(1, "x")
    lost.core.card_number_hash = "sample-card-confirmed"
    check("without feature-store a compromised card is still blocked", evaluate(lost).block_requested)
    check("without both, the rules that need no features still decide", decide(lost).action == pb.DECISION_ACTION_AUTO_DECLINE)
    print("All smoke checks passed.")
finally:
    for p in processes.values():
        p.terminate()
    for p in processes.values():
        try:
            p.wait(30)
        except subprocess.TimeoutExpired:
            p.kill()
    if containers:
        subprocess.run(["docker", "stop", "-t", "1", *containers], capture_output=True)
