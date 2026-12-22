"""Smoke test of the services as separate processes with real Redis, Kafka, Neo4j and PostgreSQL. Started by smoke.sh."""
import base64
import contextlib
import json
import math
import os
import pathlib
import random
import re
import secrets
import socket
import statistics
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request

os.environ["GRPC_ENABLE_FORK_SUPPORT"] = "0"  # programs are started while calls are running; on macOS the child would crash
import grpc  # noqa: E402
import yaml  # noqa: E402
from kafka import KafkaConsumer, KafkaProducer  # noqa: E402

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
stubs = tempfile.mkdtemp()
subprocess.run([sys.executable, "-m", "grpc_tools.protoc", f"-I{ROOT / 'api-specs/protobuf'}", f"--python_out={stubs}", f"--grpc_python_out={stubs}",
                *map(str, (ROOT / "api-specs/protobuf/fraud").rglob("*.proto"))], check=True)
sys.path.insert(0, stubs)
sys.path.insert(0, str(ROOT / "samples/gateway"))
sys.path.insert(0, str(ROOT / "samples/monitoring"))
sys.path.insert(0, str(ROOT / "samples/observability"))
import live  # noqa: E402
from observability_lib import Observability  # noqa: E402
from trace_stack import TraceStack  # noqa: E402
from edge_stack import Certificates, Client, Edge, Gateway, IdentityProvider  # noqa: E402
from edge_stack import order as json_order  # noqa: E402
from fraud.common.v1 import common_pb2 as pb  # noqa: E402
from fraud.events.v1 import case_events_pb2 as ce, transaction_events_pb2 as te  # noqa: E402
from fraud.services.v1 import detection_services_pb2 as ds, detection_services_pb2_grpc as dsg, transaction_api_pb2 as ta, transaction_api_pb2_grpc as tag  # noqa: E402

processes, logs, containers, edges = {}, {}, [], []
PICTURES = "--dashboards" in sys.argv  # shows the platform in Grafana and measures nothing
CALLS = 500 if PICTURES else 5000
TRACING = "--no-tracing" not in sys.argv  # the OpenTelemetry agent in every service, a Collector and Jaeger (Day 13)
stack = None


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
    options, traced = stack.java(name) if stack else ([], {})
    # ONNX Runtime loads a native library; allowed here instead of a warning outside the log format
    processes[name] = subprocess.Popen([os.environ["JAVA"], "--enable-native-access=ALL-UNNAMED", *options, "-jar", str(next((HERE / name / "target").glob(f"{name}-*.jar")))],
                                       env={**os.environ, "HTTP_PORT": str(http), "GRPC_PORT": str(rpc), "CONFIG_DIR": str(ROOT / "configs"), "MODEL_DIR": str(HERE / "models"), **traced, **env},
                                       stdout=logs[name], stderr=subprocess.STDOUT)
    return http, rpc


def wait_ready(name, port):
    # The agent instruments classes while they load: six services starting at once with it took up to twice as long.
    deadline = time.monotonic() + (120 if TRACING else 60)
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


@contextlib.contextmanager
def traffic(connect, new_token, card_number):
    """About 40 payments per second through the gateway, as a background for the dashboards: mostly ordinary ones, some attacks and some callers without a token."""
    stop = threading.Event()

    def client(worker):
        rng, connection, token = random.Random(worker), connect(), new_token()
        for n in range(10**9):
            if stop.wait(rng.expovariate(10)):
                return
            if n % 1000 == 999:
                token = new_token()
            kind, card = rng.random(), card_number(700000 + rng.randrange(20000))
            wanted = {"amount": {"amountMinor": str(int(rng.lognormvariate(11, 0.8))), "currency": "INR"}, "deviceFingerprintId": f"device-{card}"}
            if kind < 0.02:  # many payments of one card from a new device
                card = card_number(790000 + worker)
                wanted = {"amount": {"amountMinor": "9500000", "currency": "INR"}, "merchant": {"merchantId": "m-9", "mcc": "5732", "country": "IN"}, "deviceFingerprintId": f"new-{n}"}
            try:
                connection.send("POST", "/api/v1/transactions", None if kind > 0.97 else token, json_order(f"{run_id}-bg-{worker}-{n}", pan=card, **wanted))
            except OSError as e:  # a new connection is opened with the next payment
                print(f"info  background client {worker}: {e}", flush=True)
                connection.http.close()
                connection.http.sock = None

    threads = [threading.Thread(target=client, args=(i,), daemon=True) for i in range(4)]
    for t in threads:
        t.start()
    try:
        yield
    finally:
        stop.set()
        for t in threads:
            t.join(15)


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
    keys = pathlib.Path(stubs) / "keys"  # in the cluster the Vault agent writes these files
    keys.mkdir()
    for name in ("card", "person"):
        (keys / f"{name}.json").write_text(json.dumps({"current": 1, "keys": {"1": base64.b64encode(secrets.token_bytes(32)).decode()}}))
    postgres_password = secrets.token_hex(10)
    postgres = container("postgres:17-alpine", 5432, "PostgreSQL init process complete", "-p", "127.0.0.1::5432", "-e", "POSTGRES_USER=ingestion", "-e", f"POSTGRES_PASSWORD={postgres_password}")
    neo4j_password, kafka_port = secrets.token_hex(10), free_port()
    address = container("redis:8", 6379, "Ready to accept connections", "-p", "127.0.0.1::6379")
    neo4j = container("swe2c-neo4j", 7687, "Started.", "-p", "127.0.0.1::7687", "-e", f"NEO4J_AUTH=neo4j/{neo4j_password}", "-e", "NEO4J_server_memory_heap_max__size=1G", "-e", "NEO4J_server_memory_pagecache_size=256M")
    broker = {"NODE_ID": 1, "PROCESS_ROLES": "broker,controller", "LISTENERS": "PLAINTEXT://:9092,CONTROLLER://:9093", "ADVERTISED_LISTENERS": f"PLAINTEXT://localhost:{kafka_port}", "CONTROLLER_LISTENER_NAMES": "CONTROLLER",
              "LISTENER_SECURITY_PROTOCOL_MAP": "PLAINTEXT:PLAINTEXT,CONTROLLER:PLAINTEXT", "CONTROLLER_QUORUM_VOTERS": "1@localhost:9093", "OFFSETS_TOPIC_REPLICATION_FACTOR": 1}
    container("apache/kafka:3.9.1", 9092, "Kafka Server started", "-p", f"127.0.0.1:{kafka_port}:9092", *(x for k, v in broker.items() for x in ("-e", f"KAFKA_{k}={v}")))
    events = KafkaProducer(bootstrap_servers=f"localhost:{kafka_port}")
    topics = ("fraud.transactions.raw", "fraud.transactions.enriched", "fraud.profiles.updates", "fraud.cases.events")
    for topic in topics:
        events.partitions_for(topic)  # creates it
    if TRACING:
        stack = TraceStack(ROOT, f"swe2c-trace-{run_id}")
    fs_http, fs_rpc = start("feature-store", REDIS_URI=f"redis://{address}")
    re_http, re_rpc = start("rule-engine", FEATURE_STORE_TARGET=f"localhost:{fs_rpc}")
    ad_http, ad_rpc = start("anomaly-detection", FEATURE_STORE_TARGET=f"localhost:{fs_rpc}")
    ga_http, ga_rpc = start("graph-analysis", NEO4J_URI=f"bolt://{neo4j}", NEO4J_PASSWORD=neo4j_password, KAFKA_SERVERS=f"localhost:{kafka_port}", ARCHIVE_DIR=stubs)
    rs_http, rs_rpc = start("risk-scoring", RULE_ENGINE_TARGET=f"localhost:{re_rpc}", ANOMALY_DETECTION_TARGET=f"localhost:{ad_rpc}", GRAPH_ANALYSIS_TARGET=f"localhost:{ga_rpc}")
    ti_http, ti_rpc = start("transaction-ingestion", RISK_SCORING_TARGET=f"localhost:{rs_rpc}", CUSTOMER_PROFILE_TARGET="localhost:1", KAFKA_SERVERS=f"localhost:{kafka_port}", KEY_DIR=str(keys),
                            POSTGRES_URI=f"jdbc:postgresql://{postgres}/ingestion", POSTGRES_PASSWORD=postgres_password)
    for name, port in (("feature-store", fs_http), ("rule-engine", re_http), ("anomaly-detection", ad_http), ("graph-analysis", ga_http), ("risk-scoring", rs_http), ("transaction-ingestion", ti_http)):
        wait_ready(name, port)
    engine = dsg.RuleEngineServiceStub(grpc.insecure_channel(f"localhost:{re_rpc}"))
    models = dsg.AnomalyDetectionServiceStub(grpc.insecure_channel(f"localhost:{ad_rpc}"))
    scoring = dsg.RiskScoringServiceStub(grpc.insecure_channel(f"localhost:{rs_rpc}"))
    graph = dsg.GraphAnalysisServiceStub(grpc.insecure_channel(f"localhost:{ga_rpc}"))

    ingestion = tag.TransactionIngestionServiceStub(grpc.insecure_channel(f"localhost:{ti_rpc}"))

    def card_number(n):
        """A number of a test range with a valid check digit."""
        body = f"400000{n:09d}"
        total = sum(sum(divmod(int(d) * (2 - i % 2), 10)) for i, d in enumerate(body))
        return body + str(-total % 10)

    def order(reference, card, device, rupees=900):
        r = ta.SubmitTransactionRequest(channel_reference=f"{run_id}-{reference}", pan=card_number(card), channel=pb.CHANNEL_ECOMMERCE, market="IN", device_fingerprint_id=device, ip_address="203.0.113.9")
        r.amount.amount_minor, r.amount.currency = rupees * 100, "INR"
        r.merchant.merchant_id, r.merchant.mcc, r.merchant.country = "m-1", "5411", "IN"
        r.transaction_time.GetCurrentTime()
        return r

    def submit(r, scopes="transactions:submit cards:pan risk:read", client="acquirer-1"):
        """With the headers that the sidecar writes after it has checked the token."""
        headers = (("x-jwt-client-id", client), ("x-jwt-scope", scopes), ("x-jwt-markets", "IN")) if client else ()
        return ingestion.SubmitTransaction(r, timeout=5, metadata=headers)

    def pay(r):
        """Repeat a payment without a decision, as the answer tells the client to. On a cold machine a few missed deadlines
        open a circuit for 5 s (configs/grpc/service-policies.yaml) and every call in that time fails at once, so the
        repetition lasts longer than a circuit stays open: 20 s, 60 s on the slower shared machines of GitHub."""
        until = time.monotonic() + (60 if os.environ.get("CI") else 20)
        while True:
            try:
                return submit(r)
            except grpc.RpcError as e:
                if e.code() != grpc.StatusCode.UNAVAILABLE:
                    raise
                if time.monotonic() > until:
                    raise SystemExit("ingestion keeps missing its deadlines")
                time.sleep(0.2)

    def refusal(*args, **kw):
        try:
            submit(*args, **kw)
        except grpc.RpcError as e:
            return e.code().name
        return "accepted"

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

    # The repeat helpers below pause after a degraded answer: a few missed deadlines in a row open a circuit for 5 s
    # (configs/grpc/service-policies.yaml), and 20 calls without a pause all fall into that window.
    def settled(t):
        """Repeat a call that missed the 10 ms deadline of feature-store. Recording is idempotent, so the answer stays the same."""
        for _ in range(20):
            r = evaluate(t)
            if not r.degraded:
                return r
            time.sleep(0.5)
        raise SystemExit("feature-store keeps missing its deadline")

    def decide(t):
        return scoring.ComputeScore(ds.ComputeScoreRequest(transaction=t), timeout=5).decision

    def complete(t):
        """Repeat a decision that missed a deadline, for slow test machines."""
        for _ in range(20):
            d = decide(t)
            if not d.degraded:
                return d
            time.sleep(0.5)
        raise SystemExit(f"decisions stay degraded: {d.degraded_components}")

    def complete_enough(t):
        """Repeat until the graph has answered. Rules and model stay partial, because ingestion has no profile."""
        for _ in range(20):
            d = decide(t)
            if not any(c.startswith("graph") for c in d.degraded_components):
                return d
            time.sleep(0.5)
        raise SystemExit("the graph keeps missing its deadline")

    def metrics_of(port):
        with urllib.request.urlopen(f"http://127.0.0.1:{port}/actuator/prometheus") as r:
            return r.read().decode()

    def measure(name, call, n=CALLS):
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
        print(f"info  {'not a measurement' if PICTURES else 'MEASURED'}, one caller, {n} calls, laptop: {name} p50 {q[499]:.2f} ms, p99 {q[989]:.2f} ms, p99.9 {q[998]:.2f} ms; unanswered {unanswered}")
        limit = 10 if os.environ.get("CI") else 1  # percent; the shared machines of GitHub are slower and have neighbours
        check(f"{name}: at most {limit}% of the calls are unanswered", unanswered <= n * limit / 100, f"{unanswered} of {n}")

    def ids(r):
        return [x.rule_id for x in r.results]

    for i in range(3000):  # let the JVMs compile the hot path
        evaluate(tx(i, f"warm-{i % 500}", channel=pb.CHANNEL_ECOMMERCE if i % 2 else pb.CHANNEL_POS))
        decide(enriched(i, f"warm-{i % 500}"))
        pay(order(f"warm-{i}", i % 500, f"warm-{i % 500}"))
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
    check(f"at most {limit}% of the decisions are degraded", PICTURES or len(degraded) <= CALLS * limit / 100, f"{len(degraded)} of {CALLS} {missing}, between second {degraded[0] if degraded else 0} and {degraded[-1] if degraded else 0}")

    numbers = iter(range(10**6))
    measure("transaction-ingestion SubmitTransaction, the whole decision path", lambda t: submit(order(f"load-{next(numbers)}", hash(t.core.card_number_hash) % 100000, t.core.device_fingerprint_hash)))

    probe_http, _ = start("detection-probe", RISK_SCORING_TARGET=f"localhost:{rs_rpc}")
    wait_ready("detection-probe", probe_http)
    begin = time.monotonic()
    # Wait for the end of the first round: the time it finished is a number (NaN before), and every scenario has a value.
    def finished(state):
        value = next((line.rsplit(" ", 1)[1] for line in state.splitlines() if line.startswith("detection_probe_finished_timestamp_seconds")), "NaN")
        return not math.isnan(float(value)) and sum(line.startswith("detection_probe_correct{") for line in state.splitlines()) == len(scenarios)
    scenarios = yaml.safe_load((ROOT / "configs/monitoring/detection-probe.yaml").read_text())["scenarios"]
    while not finished(state := metrics_of(probe_http)) and time.monotonic() - begin < 30:
        time.sleep(0.2)
    caught = [line for line in state.splitlines() if line.startswith("detection_probe_correct{")]
    attacks = [line.endswith(" 1.0") for line in caught if 'fraud="true"' in line]
    # One may be missed, as in the alert: a feature read beyond its deadline leaves a rule undecided.
    check("the detection probe finds that known attacks are caught and the honest payment passes", len(attacks) == 6 and sum(attacks) >= 5 and any('fraud="false"' in line and line.endswith(" 1.0") for line in caught), caught)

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

    # From the public contract to the graph and back: ingestion, scoring, outbox, Kafka, graph, label, next payment.
    first = order("first", 900001, f"gang-{run_id}")
    answer, again = pay(first), pay(first)
    check("a payment goes through the whole platform", answer.action in (pb.DECISION_ACTION_AUTO_APPROVE, pb.DECISION_ACTION_STEP_UP_AUTH), f"score {answer.risk_score}, {pb.DecisionAction.Name(answer.action)}")
    check("the same reference gets the same answer", again.idempotent_replay and (again.transaction_id, again.risk_score, again.decided_at) == (answer.transaction_id, answer.risk_score, answer.decided_at))
    check("without a client, the scope for card numbers or the right content it is refused",
          (refusal(first, client=None), refusal(first, scopes="transactions:submit"), refusal(order("first", 900001, "other"))) == ("UNAUTHENTICATED", "PERMISSION_DENIED", "INVALID_ARGUMENT"))
    reader = KafkaConsumer("fraud.transactions.raw", "fraud.transactions.enriched", bootstrap_servers=f"localhost:{kafka_port}", auto_offset_reset="earliest", consumer_timeout_ms=3000)
    records = []

    def published_event(transaction_id):
        """What ingestion sent to Kafka for this payment."""
        for _ in range(10):
            records.extend((m.topic, m.key, m.value) for m in reader)
            for topic, _, value in records:
                if topic.endswith("enriched") and (found := te.EnrichedTransactionEvent.FromString(value)).transaction.core.transaction_id == transaction_id:
                    return found
        raise SystemExit("the outbox did not deliver the event")

    def published(transaction_id):
        return published_event(transaction_id).transaction

    core = published(answer.transaction_id).core
    dump = docker("exec", containers[0], "pg_dump", "-U", "ingestion", "--data-only", "ingestion")
    log = pathlib.Path(logs["transaction-ingestion"].name).read_text()
    number = card_number(900001)
    check("the events arrive, and the card number is not in Kafka, PostgreSQL or the log", number not in dump + log and not any(number.encode() in v for _, _, v in records), f"{len(records)} events")
    case = ce.CaseEvent(event_type=ce.CASE_EVENT_TYPE_RESOLVED, disposition=ce.CASE_DISPOSITION_CONFIRMED_FRAUD, card_number_hash=core.card_number_hash)
    case.header.occurred_at.GetCurrentTime()
    case.fraud_entities.add(type="Device", ref_hash=core.device_fingerprint_hash)
    events.send("fraud.cases.events", value=case.SerializeToString())
    events.flush()
    probe = enriched(3, "probe")  # asks the graph directly and counts nowhere
    probe.core.device_fingerprint_hash = core.device_fingerprint_hash
    begin = time.monotonic()
    while not analyse(probe).HasField("hops_to_known_fraud"):
        if time.monotonic() - begin > 30:
            raise SystemExit("the label did not reach the graph")
        time.sleep(0.05)
    after, control = pay(order("after", 900005, f"gang-{run_id}")), pay(order("control", 900006, f"honest-{run_id}"))
    # The client sees only the action. The reason comes from scoring the same event again, which counts nothing twice.
    why, why_not = complete_enough(published(after.transaction_id)), complete_enough(published(control.transaction_id))
    check("after the case is closed, a new card on that device is not approved, and the reason is the device", after.action != pb.DECISION_ACTION_AUTO_APPROVE and why.hops_to_known_fraud == 1, why.explanation_text)
    check("the same order from another device has no link to fraud", not why_not.HasField("hops_to_known_fraud"), f"score {control.risk_score}")

    def traced_checks(partner, token):
        """Day 13: one trace from the gateway to Kafka, the trace id in logs and events, what the tail sampler keeps, no card numbers."""
        trace_id, card = secrets.token_hex(16), card_number(900011)
        # A device of the fraud ring found above: the payment is not approved, so the sampler must keep its trace.
        status, headers, body = partner.send("POST", "/api/v1/transactions", token, json_order(f"{run_id}-edge-traced", pan=card, deviceFingerprintId=f"gang-{run_id}"),
                                             traceparent=f"00-{trace_id}-{secrets.token_hex(8)}-01")
        check("a payment from a device of the fraud ring is not approved at the gateway either", status == 200 and body["action"] != "DECISION_ACTION_AUTO_APPROVE", body)
        wanted = {"api-gateway", "gateway-guard", "transaction-ingestion", "risk-scoring", "rule-engine", "anomaly-detection", "graph-analysis", "feature-store"}
        begin, trace = time.monotonic(), None
        while time.monotonic() - begin < 60:
            trace = stack.trace(trace_id)
            if trace and wanted <= stack.services(trace) and stack.spans(trace, "transaction-ingestion", "producer") and stack.spans(trace, "graph-analysis", "consumer"):
                break
            time.sleep(1)
        found = stack.services(trace) if trace else set()
        check("one trace from the gateway through the guard, ingestion, risk-scoring, the engines, feature-store and Kafka to the graph",
              trace is not None and wanted <= found and stack.spans(trace, "transaction-ingestion", "producer") and stack.spans(trace, "graph-analysis", "consumer"),
              f"after {time.monotonic() - begin:.0f} s: {sorted(found)}, missing {sorted(wanted - found)}")
        per_service = {name: len(stack.spans(trace, name)) for name in sorted(found)}
        promised = Observability(ROOT).tracing["storage"]["spans_per_payment"]
        print(f"info  MEASURED: {len(trace['spans'])} spans in the trace of one payment {per_service}; tracing.yaml says {promised}")
        check("the trace is about as large as the storage estimate assumes (within 25%)", abs(len(trace["spans"]) - promised) <= promised / 4, f"{len(trace['spans'])} against {promised}")
        check("the event in Kafka carries the trace id in its header", published_event(body["transactionId"]).header.trace_id == trace_id)
        # Envoy writes its access log in blocks, every 10 s by default (--file-flush-interval-msec).
        flushed = time.monotonic() + 15
        while trace_id not in edges[0].logs() and time.monotonic() < flushed:
            time.sleep(1)
        check("the access log of the gateway has the trace id", trace_id in edges[0].logs())

        mandatory = [f["name"] for f in Observability(ROOT).logging["mandatory"]]
        lines = {name: pathlib.Path(f.name).read_text().splitlines() for name, f in logs.items()}
        lines["gateway-guard"] = edges[0].log_file.read_text().splitlines()
        wrong = [f"{name}: {line[:160]}" for name, ls in lines.items() for line in ls if line.strip() and (not line.startswith("{") or not all(k in json.loads(line) for k in mandatory))]
        check("every line of every Java service is JSON with the mandatory fields", not wrong, f"{len(wrong)} lines, first: {wrong[:3]}" if wrong else f"{sum(map(len, lines.values()))} lines")
        decided = [json.loads(line) for line in lines["risk-scoring"] if trace_id in line]
        # One line per decision that is not an approval: "decision", or "decision-degraded" when an engine was missing.
        mine = [d for d in decided if d.get("event.action") in ("decision", "decision-degraded") and d.get("trace.id") == trace_id]
        check("risk-scoring writes one line for the decision, with the trace id and the action", len(mine) == 1 and mine[0].get("fraud.decision.action", "").startswith("DECISION_ACTION_"), decided)

        time.sleep(stack.decision_wait_s + 3)  # every trace of the test has been decided
        counts = {}
        for line in metrics_of(rs_http).splitlines():
            if line.startswith("decision_seconds_count{"):
                action = re.search(r'action="([A-Z_]+)"', line)[1]
                counts[action] = counts.get(action, 0) + float(line.rsplit(" ", 1)[1])
        kept = {}
        for action in counts:
            kept[action] = len(stack.search("risk-scoring", {"fraud.decision.action": action}))
        approve = "DECISION_ACTION_AUTO_APPROVE"
        # Degraded approvals are all kept (policy "degraded"); here many are, as customer-profile does not exist.
        # The 2% sample is measured on the full approvals: all approvals minus the degraded ones, which are all in Jaeger.
        degraded = len(stack.search("risk-scoring", {"fraud.decision.action": approve, "fraud.decision.degraded": "true"}))
        full_kept = len(stack.search("risk-scoring", {"fraud.decision.action": approve, "fraud.decision.degraded": "false"}))
        check("the search tells degraded and full approvals apart", degraded + full_kept == kept.get(approve, 0), f"{degraded} + {full_kept} against {kept.get(approve, 0)}")
        share = full_kept / max(counts.get(approve, 0) - degraded, 1)
        print(f"info  decisions made {dict((k, int(v)) for k, v in counts.items())}; traces kept {kept}")
        if any(n >= 10000 for n in kept.values()):
            print("info  a search reached the limit of 10,000 traces of Jaeger; the counts below are lower limits")
        check("the tail sampler keeps every decision that is not an approval", all(kept[a] >= counts[a] for a in counts if a != approve), f"made {counts}, kept {kept}")
        check("every degraded approval, and a small share of the full ones (2% at random, plus slow ones)", 0.005 <= share <= 0.10,
              f"{degraded} degraded kept; {share:.1%} of {counts.get(approve, 0) - degraded:.0f} full approvals")
        check("the search filters by attribute (a value nobody sets finds nothing)", not stack.search("risk-scoring", {"fraud.decision.action": "NO_SUCH_ACTION"}))
        probes = [stack.trace(i) for i in stack.search("detection-probe")[:50]]
        declined = [stack.trace(i) for i in stack.search("risk-scoring", {"fraud.decision.action": "DECISION_ACTION_AUTO_DECLINE"})[:50]]
        check("the payments of the detection probe are traced as probes", probes and all(any(t["key"] == "fraud.scenario" for s in p["spans"] for t in s["tags"]) for p in probes), f"{len(probes)} traces")
        text = json.dumps(trace) + json.dumps(probes) + json.dumps(declined)
        check("no test card number in the kept traces", not re.search(r"400000[0-9]{10}", text) and card not in text, f"{len(text) // 1000} kB of traces read")

    # The same platform from outside: HTTPS and JSON through the gateway.
    work = pathlib.Path(tempfile.mkdtemp(prefix="smoke-gateway-"))
    work.chmod(0o755)
    tls, model = Certificates(work), Gateway(ROOT)
    idp = IdentityProvider(tls, model.mesh.mesh["istio"]["jwt"])
    guard_options, guard_env = stack.java("gateway-guard") if stack else ([], {})
    edges.append(Edge(work, "smoke", tls, idp, address, {**{service: ti_rpc for service, _ in model.upstreams()}, **({"otel-collector": stack.collector} if stack else {})},
                      java_options=guard_options, guard_env=guard_env, network=stack.network if stack else None))
    edges[0].wait()
    partner, stranger = Client(edges[0], tls, "acquirer"), Client(edges[0], tls)
    token = idp.token("acquirer-large-1", "transactions:submit cards:pan risk:read", certificate=tls.thumbprint("acquirer"))
    wanted = json_order(f"{run_id}-edge", pan=card_number(900010))
    for _ in range(50):  # the first calls of a new process miss their deadlines, of the guard (503) or of the route (504)
        status, headers, body = partner.send("POST", "/api/v1/transactions", token, wanted)
        if status not in (503, 504):
            break
        time.sleep(0.2)
    check("a payment with a card number goes through the gateway", status == 200 and body["action"].startswith("DECISION_ACTION_") and headers["x-ratelimit-limit"] == "1000", body)
    for _ in range(50):  # the refusal goes another way through the guard, which is cold at first as well
        refused = stranger.send("POST", "/api/v1/transactions", token, wanted)[0]
        if refused not in (503, 504):
            break
        time.sleep(0.2)
    check("without the certificate of the client it does not", refused == 401, f"status {refused}")
    check("the card number is not in the logs of the gateway", card_number(900010) not in edges[0].logs() + edges[0].log_file.read_text())
    check("decisions are counted per client, for the adaptive limit", f'client_decisions_total{{action="{body["action"].removeprefix("DECISION_ACTION_")}",client_id="acquirer-large-1"}}' in metrics_of(ti_http))

    if stack:
        traced_checks(partner, token)

    metrics = metrics_of(re_http)
    check("every rule has its own metric", 'rule_evaluation_seconds_bucket{' in metrics and 'rule="VEL-001"' in metrics and 'mode="shadow"' in metrics)

    http_ports = {"feature-store": fs_http, "rule-engine": re_http, "anomaly-detection": ad_http, "graph-analysis": ga_http, "risk-scoring": rs_http, "transaction-ingestion": ti_http, "detection-probe": probe_http, "gateway-guard": edges[0].http}
    with urllib.request.urlopen(f"http://127.0.0.1:{edges[0].stats}/stats/prometheus") as r:
        envoy = r.read().decode()
    found, wrong = live.compare({"api-gateway": envoy, **{name: metrics_of(port) for name, port in http_ports.items()}})
    check("the services expose the metrics that alerts and dashboards use", not wrong, wrong or f"{found} metrics")
    if PICTURES:
        with traffic(lambda: Client(edges[0], tls, "acquirer"), lambda: idp.token("acquirer-large-1", "transactions:submit cards:pan risk:read", certificate=tls.thumbprint("acquirer")), card_number):
            live.dashboards({"api-gateway": edges[0].stats, **http_ports}, free_port, check)

    # After a minute of searches in Jaeger the path is cold: once, rule-engine and anomaly-detection missed their deadlines
    # on the first call as well. A few missed calls in a row also open the circuit to feature-store for 5 s
    # (configs/grpc/service-policies.yaml), and every decision in that time lacks rules. This check is about the graph, so the
    # path is warmed first, and the circuits get the time to close that the warm-up itself may have opened (20 slow calls of
    # 20 are enough); then the call is repeated once a second for up to 15 s.
    for i in range(300):
        decide(enriched(i, "warm"))
    time.sleep(6)
    processes["graph-analysis"].terminate()
    processes["graph-analysis"].wait(30)
    for attempt in range(1, 16):
        d = decide(enriched(2, "good"))
        # Only the graph: also not "rules:partial" or "ml:partial", which make the approval limit stricter (ADR-015).
        only_graph = list(d.degraded_components) == ["graph"]
        if only_graph:
            break
        time.sleep(1)
    check("without graph-analysis there is still a decision, marked degraded", only_graph and d.action == pb.DECISION_ACTION_AUTO_APPROVE,
          f"score {d.risk_score}, margin {d.safety_margin_applied}, missing {list(d.degraded_components)}, attempt {attempt}")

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

    processes["risk-scoring"].terminate()
    processes["risk-scoring"].wait(30)
    unfinished = order("unfinished", 900007, "d-1")
    check("without risk-scoring a payment is refused and can be repeated", refusal(unfinished) == "UNAVAILABLE")

    processes["feature-store"].terminate()
    processes["feature-store"].wait(30)
    r = evaluate(tx(8, "burst"))
    check("without feature-store the engine still answers, marked degraded", r.degraded and "txn_count_10m" in r.missing_features and ids(r) == [])
    lost = tx(1, "x")
    lost.core.card_number_hash = "sample-card-confirmed"
    check("without feature-store a compromised card is still blocked", evaluate(lost).block_requested)
    print("All smoke checks passed.")
finally:
    for edge in edges:
        edge.stop()
    for p in processes.values():
        p.terminate()
    for p in processes.values():
        try:
            p.wait(30)
        except subprocess.TimeoutExpired:
            p.kill()
    if containers:
        subprocess.run(["docker", "stop", "-t", "1", *containers], capture_output=True)
    if stack:  # after the services, so that their last spans still reach the Collector
        stack.stop()
