"""Smoke test of rule-engine and feature-store as separate processes with a real Redis. Started by smoke.sh."""
import os
import pathlib
import socket
import statistics
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

import grpc

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
stubs = tempfile.mkdtemp()
subprocess.run([sys.executable, "-m", "grpc_tools.protoc", f"-I{ROOT / 'api-specs/protobuf'}", f"--python_out={stubs}", f"--grpc_python_out={stubs}",
                *map(str, (ROOT / "api-specs/protobuf/fraud").rglob("*.proto"))], check=True)
sys.path.insert(0, stubs)
from fraud.common.v1 import common_pb2 as pb  # noqa: E402
from fraud.services.v1 import detection_services_pb2 as ds, detection_services_pb2_grpc as dsg  # noqa: E402

processes, logs = {}, {}


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def start(name, **env):
    http, rpc = free_port(), free_port()
    logs[name] = open(pathlib.Path(stubs) / f"{name}.log", "w+")
    processes[name] = subprocess.Popen([os.environ["JAVA"], "-jar", str(next((HERE / name / "target").glob(f"{name}-*.jar")))],
                                       env={**os.environ, "HTTP_PORT": str(http), "GRPC_PORT": str(rpc), "CONFIG_DIR": str(ROOT / "configs"), **env}, stdout=logs[name], stderr=subprocess.STDOUT)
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


def check(what, ok, detail=""):
    print(f"{'ok  ' if ok else 'FAIL'}  {what}" + (f"  {detail}" if detail else ""))
    if not ok:
        raise SystemExit(1)


redis = subprocess.run(["docker", "run", "-d", "--rm", "-p", "127.0.0.1::6379", "redis:8"], check=True, capture_output=True, text=True).stdout.strip()
try:
    address = subprocess.run(["docker", "port", redis, "6379"], check=True, capture_output=True, text=True).stdout.split()[0]
    while "PONG" not in subprocess.run(["docker", "exec", redis, "redis-cli", "ping"], capture_output=True, text=True).stdout:
        time.sleep(0.1)
    fs_http, fs_rpc = start("feature-store", REDIS_URI=f"redis://{address}")
    re_http, re_rpc = start("rule-engine", FEATURE_STORE_TARGET=f"localhost:{fs_rpc}")
    wait_ready("feature-store", fs_http)
    wait_ready("rule-engine", re_http)
    engine = dsg.RuleEngineServiceStub(grpc.insecure_channel(f"localhost:{re_rpc}"))

    def evaluate(t):
        return engine.Evaluate(ds.EvaluateRequest(transaction=t), timeout=5)

    def settled(t):
        """Repeat a call that missed the 10 ms deadline of feature-store. Recording is idempotent, so the answer stays the same."""
        for _ in range(20):
            r = evaluate(t)
            if not r.degraded:
                return r
        raise SystemExit("feature-store keeps missing its deadline")

    def ids(r):
        return [x.rule_id for x in r.results]

    for i in range(3000):  # let the JVMs compile the hot path
        evaluate(tx(i, f"warm-{i % 500}", channel=pb.CHANNEL_ECOMMERCE if i % 2 else pb.CHANNEL_POS))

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

    with urllib.request.urlopen(f"http://127.0.0.1:{re_http}/actuator/prometheus") as r:
        metrics = r.read().decode()
    check("every rule has its own metric", 'rule_evaluation_seconds_bucket{' in metrics and 'rule="VEL-001"' in metrics and 'mode="shadow"' in metrics)

    processes["feature-store"].terminate()
    processes["feature-store"].wait(30)
    r = evaluate(tx(8, "burst"))
    check("without feature-store the engine still answers, marked degraded", r.degraded and "txn_count_10m" in r.missing_features and ids(r) == [])
    lost = tx(1, "x")
    lost.core.card_number_hash = "sample-card-confirmed"
    check("without feature-store a compromised card is still blocked", evaluate(lost).block_requested)
    print("All smoke checks passed.")
finally:
    for p in processes.values():
        p.terminate()
    for p in processes.values():
        try:
            p.wait(30)
        except subprocess.TimeoutExpired:
            p.kill()
    subprocess.run(["docker", "stop", "-t", "1", redis], capture_output=True)
