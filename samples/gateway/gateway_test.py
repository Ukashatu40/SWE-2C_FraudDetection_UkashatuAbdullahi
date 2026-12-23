"""Sends real HTTPS requests through two gateways that share one Redis (Day 11).

  Envoy with the generated configuration + gateway-guard, twice -> stand-ins for the services behind them

Needs Docker and the jar of gateway-guard (mvn install in samples/platform). About 2 minutes.
Usage (repository root): JAVA=/path/to/java25 python samples/gateway/gateway_test.py   Writes docs/05-apis/gateway-test-report.md.
"""
import collections
import concurrent.futures
import hashlib
import itertools
import json
import os
import pathlib
import secrets
import shutil
import ssl
import statistics
import subprocess
import sys
import tempfile
import threading
import time
import urllib.request

os.environ["GRPC_ENABLE_FORK_SUPPORT"] = "0"  # the test starts programs while the stand-ins run
import grpc  # noqa: E402
import yaml  # noqa: E402

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from edge_stack import ROOT, Certificates, Client, Edge, Gateway, IdentityProvider, free_port, order, sh  # noqa: E402

REPORT = ROOT / "docs/05-apis/gateway-test-report.md"
work = pathlib.Path(tempfile.mkdtemp(prefix="gateway-test-"))
work.chmod(0o755)
sh(sys.executable, "-m", "grpc_tools.protoc", f"-I{ROOT / 'api-specs/protobuf'}", f"--python_out={work}", *(ROOT / "api-specs/protobuf/fraud").rglob("*.proto"))
sys.path.insert(0, str(work))
from fraud.services.v1 import operations_api_pb2 as oa, transaction_api_pb2 as ta  # noqa: E402

PAN = "4000001234567899"
results, started = [], time.time()


def check(group, what, ok, detail=""):
    results.append((group, what, bool(ok), str(detail)))
    print(f"[{time.time() - started:4.0f} s] {'ok  ' if ok else 'FAIL'}  {what}" + (f"  {detail}" if detail or not ok else ""), flush=True)


class Service(grpc.GenericRpcHandler):
    """Stands for one service. Remembers what arrives and fails when a test says so."""

    def __init__(self, methods):
        self.methods, self.seen, self.error, self.delay = methods, [], None, 0
        self.port = free_port()
        self.server = grpc.server(concurrent.futures.ThreadPoolExecutor(64), handlers=(self,), options=[("grpc.so_reuseport", 0)])
        self.server.add_insecure_port(f"0.0.0.0:{self.port}")
        self.server.start()

    def service(self, details):
        name = details.method.rsplit("/", 1)[1]
        if name not in self.methods:
            return None
        request, answer = self.methods[name]

        def call(message, context):
            error = self.error(len(self.seen)) if callable(self.error) else self.error
            self.seen.append((name, message, {k: v for k, v in context.invocation_metadata()}, context.time_remaining()))
            time.sleep(self.delay)
            if error:
                context.abort(error, "planned by the test")
            return answer(message)
        return grpc.unary_unary_rpc_method_handler(call, request_deserializer=request.FromString, response_serializer=lambda m: m.SerializeToString())


def submitted(m):
    r = ta.SubmitTransactionResponse(transaction_id="t-" + m.channel_reference, action=1, risk_score=12)
    r.decided_at.GetCurrentTime()
    return r


services = {
    "transaction-ingestion": Service({"SubmitTransaction": (ta.SubmitTransactionRequest, submitted)}),
    "risk-scoring": Service({"GetRiskScore": (ta.GetRiskScoreRequest, lambda m: ta.GetRiskScoreResponse(transaction_id=m.transaction_id, risk_score=12, action=1))}),
    "case-management": Service({"ListCases": (oa.ListCasesRequest, lambda m: oa.ListCasesResponse()), "DecideCase": (oa.DecideCaseRequest, lambda m: oa.DecideCaseResponse())}),
    "rule-engine": Service({"ListRules": (oa.ListRulesRequest, lambda m: oa.ListRulesResponse()), "CreateRule": (oa.CreateRuleRequest, lambda m: oa.CreateRuleResponse())}),
    "analytics": Service({"GetDashboardMetrics": (oa.GetDashboardMetricsRequest, lambda m: oa.GetDashboardMetricsResponse())}),
}


def rush(clients, count, call):
    """The same call from many connections at once, spread over the gateways. Returns the statuses and the time it took."""
    jobs, lock, out = iter(range(count)), threading.Lock(), []

    def run(client):
        while True:
            with lock:
                i = next(jobs, None)
            if i is None:
                return
            out.append(call(client, i))

    begin = time.monotonic()
    threads = [threading.Thread(target=run, args=(c,)) for c in clients]
    [t.start() for t in threads]
    [t.join() for t in threads]
    return out, time.monotonic() - begin


def counted_locally():
    """Requests for which Redis needed more than its 5 ms. Each gateway then allows its own share, on top of the shared count."""
    return int(sum(e.metric("gateway_counted_locally_total") for e in edges))


def percentile(values, p):
    return statistics.quantiles(values, n=1000, method="inclusive")[int(p * 10) - 1]


edges, redis_name = [], f"fraud-gateway-redis-{secrets.token_hex(3)}"
try:
    g = Gateway(ROOT)
    tls = Certificates(work)
    idp = IdentityProvider(tls, g.mesh.mesh["istio"]["jwt"])
    redis_port = free_port()
    sh("docker", "run", "-d", "--rm", "--name", redis_name, "-p", f"127.0.0.1:{redis_port}:6379", "redis:8")
    api_key = secrets.token_hex(32)
    registry = yaml.safe_load((ROOT / "configs/gateway/clients.yaml").read_text())
    key = next(c for c in registry["clients"] if c["id"] == "legacy-pos-1")["api_key"]
    key.update(sha256=hashlib.sha256(api_key.encode()).hexdigest(), networks=["0.0.0.0/0"])  # the address of the test is that of the Docker network
    registry["clients"].append({"id": "shop-1", "contract": "small-merchant"})
    registry["clients"].append({"id": "shop-2", "contract": "small-merchant"})
    (work / "clients.yaml").write_text(yaml.safe_dump(registry))
    upstreams = {n: s.port for n, s in services.items()} | {"audit-compliance": idp.port}
    edges = [Edge(work, n, tls, idp, f"127.0.0.1:{redis_port}", upstreams, work / "clients.yaml") for n in ("a", "b")]
    for e in edges:
        e.wait()
    a, b = (Client(e, tls) for e in edges)
    with_certificate = Client(edges[0], tls, "acquirer")
    ingestion, scoring, cases, rules, analytics = services.values()
    SUBMIT, SCORE = "/api/v1/transactions", "/api/v1/transactions/{}/risk-score"
    pay = idp.token("acquirer-large-1", "transactions:submit risk:read")
    for c in (a, b, with_certificate):  # warm-up; a cold JVM needs longer than the 50 ms of the guard
        for i in range(400):
            c.send("POST", SUBMIT, pay, order(f"warm-{i}"))
            if i % 100 == 99:
                time.sleep(0.2)
    check("Start", "two gateways answer", a.send("POST", SUBMIT, pay, order("first"))[0] == b.send("POST", SUBMIT, pay, order("second"))[0] == 200)

    # ---- transport
    try:
        Client(edges[0], tls, version=ssl.TLSVersion.TLSv1_2).send("GET", SUBMIT)
        old = "accepted"
    except ssl.SSLError as error:
        old = error.reason
    check("Transport", "TLS 1.2 is refused", old != "accepted", old)
    try:
        status = Client(edges[0], tls, "stranger").send("POST", SUBMIT, pay, order("stranger"))[0]
    except (ssl.SSLError, ConnectionError, OSError) as error:
        status = type(error).__name__
    check("Transport", "a client certificate of an unknown authority ends the connection", not isinstance(status, int), status)

    serial = lambda: int(ssl.create_default_context(cafile=str(tls.dir / "server-ca.pem")) and Client(edges[0], tls).http.sock.getpeercert()["serialNumber"], 16)  # noqa: E731
    before = serial()
    tls.issue("next", "server-ca", "api.shieldpay.example")
    (tls.dir / "next.key").chmod(0o644)
    # key and certificate change together, as Kubernetes does it for a secret
    sh("docker", "exec", "-u", "0", edges[0].container, "sh", "-c", "cd /etc/envoy/tls && mv -f next.key tls.key && mv -f next.crt tls.crt")
    deadline = time.monotonic() + 10
    while serial() == before and time.monotonic() < deadline:
        time.sleep(0.1)
    check("Transport", "a renewed certificate is used without a restart, and open connections stay", serial() != before and a.send("POST", SUBMIT, pay, order("renewed"))[0] == 200)

    # ---- who may call what
    everything = " ".join(sorted({s for r, _, _ in g.all_routes() for s in r["auth"]["scopes"]} | {"risk:explain", "cards:pan"}))
    bodies = {"submit-transaction": order("matrix"), "decide-case": {"disposition": "CASE_DISPOSITION_CONFIRMED_FRAUD", "justification": "test", "expectedVersion": "1"}}
    spec = yaml.safe_load((ROOT / "api-specs/openapi/fraud-api.v1.yaml").read_text())
    bodies["create-rule"] = next(iter(spec["paths"]["/api/v1/rules"]["post"]["requestBody"]["content"]["application/json"]["examples"].values()))["value"]
    wrong, tried = [], 0
    for i, (r, service, _) in enumerate(g.all_routes()):
        scopes, path = set(r["auth"]["scopes"]), (r.get("path") or r["prefix"] + "entries").replace("{transaction_id}", "t-1").replace("{case_id}", "c-1")
        machine_ok, person_ok = "oauth2_client_credentials" in r["auth"]["schemes"], "oidc_jwt" in r["auth"]["schemes"]
        for caller, token, want in (
                ("machine, all scopes", idp.token("acquirer-large-1", everything), 200 if machine_ok else 403),
                ("machine, without the scope", idp.token("acquirer-large-1", " ".join(set(everything.split()) - scopes)), 403),
                ("person, all scopes", idp.token(f"person-{i}", everything, roles=["r"]), 200 if person_ok else 403),
                ("person, without the scope", idp.token(f"person-{i}", " ".join(set(everything.split()) - scopes), roles=["r"]), 403)):
            status, _, body = a.send(r["method"], path, token, bodies.get(r["id"]))
            tried += 1
            if status != want:
                wrong.append((r["id"], caller, status, body))
    check("Permissions", f"{tried} combinations of route, kind of caller and scope", not wrong, wrong or "as designed")

    # ---- bad credentials; every one counts against the address, so the counter is emptied between groups
    forget = lambda: sh("docker", "exec", redis_name, "redis-cli", "FLUSHALL")  # noqa: E731
    forget()
    now = int(time.time())
    bad = {"no token": None, "expired": idp.token("acquirer-large-1", everything, exp=now - 120), "for another audience": idp.token("acquirer-large-1", everything, aud="other"), "from another issuer": idp.token("acquirer-large-1", everything, iss="https://evil.example/"),
           "algorithm none": idp.token("acquirer-large-1", everything, alg="none"), "HS256 with the public key": idp.token("acquirer-large-1", everything, alg="HS256"), "changed signature": pay[:-6] + "AAAAAA",
           "without an end": idp.token("acquirer-large-1", everything, exp=None), "garbage": "abc"}
    got = {name: a.send("POST", SUBMIT, token, order("bad"))[0] for name, token in bad.items()}
    check("Credentials", f"{len(bad)} bad tokens get 401", set(got.values()) == {401}, got)
    seen = len(ingestion.seen)
    forged = a.send("POST", SUBMIT, None, order("forged"), x_jwt_client_id="acquirer-large-1", x_jwt_scope=everything, x_client_id="acquirer-large-1")[0]
    a.send("POST", SUBMIT, pay, order("forged-2"), x_jwt_client_id="someone-else", x_jwt_scope="cards:pan")
    headers = ingestion.seen[-1][2]
    check("Credentials", "identity headers of a client are ignored", forged == 401 and len(ingestion.seen) == seen + 1 and headers["x-jwt-client-id"] == "acquirer-large-1" and "cards:pan" not in headers["x-jwt-scope"], headers["x-jwt-client-id"])
    old_key = a.send("POST", SUBMIT, None, order("legacy"), x_api_key=api_key)[0]
    headers = ingestion.seen[-1][2]
    check("Credentials", "an API key is replaced by a token of the identity provider", old_key == 200 and headers["authorization"].startswith("Bearer ey") and "x-api-key" not in headers and headers["x-jwt-client-id"] == "legacy-pos-1" and idp.issued[0]["client_assertion"].count(".") == 2)
    check("Credentials", "a wrong API key, or the right one on another route, gets 401 or 403", (a.send("POST", SUBMIT, None, order("legacy"), x_api_key="wrong")[0], a.send("GET", SCORE.format("t-1"), None, x_api_key=api_key)[0]) == (401, 403))

    # ---- card numbers
    bound = idp.token("acquirer-large-1", "transactions:submit cards:pan", certificate=tls.thumbprint("acquirer"))
    got = {"bound token and its certificate": with_certificate.send("POST", SUBMIT, bound, order("pan-1", pan=PAN))[0], "bound token without certificate": a.send("POST", SUBMIT, bound, order("pan-2", pan=PAN))[0],
           "bound token, certificate of another partner": Client(edges[0], tls, "other-partner").send("POST", SUBMIT, bound, order("pan-3", pan=PAN))[0],
           "unbound token": with_certificate.send("POST", SUBMIT, idp.token("acquirer-large-1", "transactions:submit cards:pan"), order("pan-4", pan=PAN))[0],
           "without the scope": with_certificate.send("POST", SUBMIT, idp.token("acquirer-large-1", "transactions:submit", certificate=tls.thumbprint("acquirer")), order("pan-5", pan=PAN))[0],
           "API key": a.send("POST", SUBMIT, None, order("pan-6", pan=PAN), x_api_key=api_key)[0]}
    check("Card numbers", "only a token bound to the certificate of the connection may send one", list(got.values()) == [200, 401, 401, 403, 403, 403], got)

    # ---- transformation and validation
    _, _, answer = a.send("POST", SUBMIT, pay, order("json"))
    m = ingestion.seen[-1]
    check("Transformation", "JSON becomes Protobuf and back: numbers as text, names of enums, no default values", m[1].amount.amount_minor == 90000 and m[1].channel == 2 and answer["action"] == "DECISION_ACTION_AUTO_APPROVE" and "idempotentReplay" not in answer, json.dumps(answer))
    check("Transformation", "the service gets the deadline of the contract", 0.1 < m[3] <= 0.15, f"{m[3] * 1000:.0f} of 150 ms left")
    reader, decider, writer = (idp.token("analyst-1", s, roles=["fraud-analyst"]) for s in ("cases:read", "cases:decide", "rules:write"))
    s1 = a.send("GET", "/api/v1/cases?status=CASE_STATUS_OPEN&status=CASE_STATUS_IN_REVIEW&pageSize=25", reader)
    listed = cases.seen[-1][1]
    s2 = a.send("PUT", "/api/v1/cases/c-77/decision", decider, bodies["decide-case"])
    decided = cases.seen[-1][1]
    check("Transformation", "repeated parameters, path fields and 64-bit numbers arrive", s1[0] == s2[0] == 200 and len(listed.status) == 2 and listed.page_size == 25 and (decided.case_id, decided.expected_version) == ("c-77", 1), (s1[0], s2[0], decided.case_id))
    before = len(ingestion.seen)
    cvv = with_certificate.send("POST", SUBMIT, bound, {**order("cvv", pan=PAN), "cvv": "123"})
    wrong_place = a.send("POST", SUBMIT, pay, order("place", channel=PAN))
    got = [cvv[0], wrong_place[0], a.send("POST", SUBMIT, pay, "{")[0], a.send("POST", SUBMIT, pay, order("long", deviceFingerprintId="x" * 70000))[0], a.send("GET", "/api/v1/cases?unknown=1", reader)[0]]
    check("Validation", "unknown field, wrong value, broken JSON, 70 KB and unknown parameter are refused before the service", got == [400, 400, 400, 413, 400] and len(ingestion.seen) == before, (got, cvv[2]["message"]))
    check("Validation", "the refusal does not repeat the value", PAN not in json.dumps([cvv[2], wrong_place[2]]), wrong_place[2]["message"])
    ingestion.error = grpc.StatusCode.ABORTED
    s = a.send("POST", SUBMIT, pay, order("abort"))
    ingestion.error = None
    unknown = a.send("GET", "/api/v1/nothing", pay)
    check("Transformation", "errors have one form: google.rpc.Status as JSON", s[0] == 409 and s[2]["code"] == 10 and unknown[0] == 404 and unknown[2]["code"] == 5, (s[2], unknown[2]))
    good_id, bad_id = a.send("POST", SUBMIT, pay, order("id"), x_correlation_id="order-12345678")[1]["x-correlation-id"], a.send("POST", SUBMIT, pay, order("id"), x_correlation_id="x\" injected=\"1")[1]["x-correlation-id"]
    check("Transformation", "a correlation id is kept, a dangerous one is replaced", good_id == "order-12345678" == ingestion.seen[-2][2]["x-correlation-id"] and "injected" not in bad_id, bad_id)

    # ---- cache
    reads = lambda c, token, i, q="": c.send("GET", SCORE.format(i) + q, token)  # noqa: E731
    reader_1, reader_2 = idp.token("issuer-core-1", "risk:read"), idp.token("acquirer-large-1", "risk:read risk:explain")
    for i in range(50):  # warm-up of this path, every time another transaction
        reads((a, b)[i % 2], reader_1, f"warm-{i}")
    time.sleep(1.1)
    begin = len(scoring.seen)
    first, second, third = reads(a, reader_1, "t-9"), reads(a, reader_1, "t-9"), reads(b, reader_1, "t-9")
    same = first[2] == second[2] == third[2]
    asked = len(scoring.seen) - begin
    reads(a, reader_2, "t-9")
    other = len(scoring.seen) - begin
    denied = [reads(a, reader_1, "t-9", q)[0] for q in ("?include_explanation=true", "?includeExplanation=true", "?includeExplanation=1")]
    time.sleep(5.2)
    reads(a, reader_1, "t-9")
    check("Cache", "a repeated question within 5 s is answered without the service, by both gateways", same and asked == 1 and second[1].get("x-cache") == third[1].get("x-cache") == "hit", f"3 questions, {asked} reached the service")
    check("Cache", "another client gets its own answer, and after 5 s the service is asked again", other == 2 and len(scoring.seen) - begin == 3)
    check("Cache", "the explanation needs its scope in every spelling, also when the answer is cached", denied == [403] * 3, denied)
    scoring.error = grpc.StatusCode.NOT_FOUND
    reads(a, reader_1, "t-10")
    scoring.error = None
    check("Cache", "an error is not kept", reads(a, reader_1, "t-10")[0] == 200)

    # ---- limits
    forget()
    pool = [Client(edges[i % 2], tls) for i in range(40)]
    shop = idp.token("shop-1", "transactions:submit")
    locally = counted_locally()
    out, took = rush(pool[:8], 600, lambda c, i: c.send("POST", SUBMIT, shop, order(f"burst-{i}")))
    count = collections.Counter(s for s, _, _ in out)
    locally = counted_locally() - locally
    share = 100 // g.mesh.services["api-gateway"]["replicas"]
    most = 100 * (1 + took) + 1 + min(locally, 2 * share * (1 + took))  # the limit at once, and then its rate
    check("Limits", "100 per second hold over both gateways", 100 <= count[200] <= most and count[200] + count[429] == 600, f"600 requests in {took:.2f} s: {count[200]} passed, at most {most:.0f} expected, {locally} counted locally")
    refused = next(x for x in out if x[0] == 429)
    check("Limits", "a refusal says when to come back", refused[1]["x-ratelimit-limit"] == "100" and refused[1]["x-ratelimit-remaining"] == "0" and int(refused[1]["retry-after"]) >= 1 and refused[2]["code"] == 8, {k: v for k, v in refused[1].items() if "rate" in k or "retry" in k})
    other_client = a.send("POST", SUBMIT, pay, order("neighbour"))
    check("Limits", "another client is not affected", other_client[0] == 200 and other_client[1]["x-ratelimit-limit"] == "1000", other_client[1]["x-ratelimit-remaining"])
    forget()
    locally = counted_locally()
    out, _ = rush(pool[:8], 120, lambda c, i: c.send("POST", SUBMIT, f"guess-{i}", order("guess"), x_forwarded_for=f"198.51.100.{i}"))
    count = collections.Counter(s for s, _, _ in out)
    locally = counted_locally() - locally
    valid = a.send("POST", SUBMIT, pay, order("same-address"))[0]
    check("Limits", "50 guesses per minute and address over both gateways; a false X-Forwarded-For does not help", 50 <= count[401] <= 50 + min(locally, 2 * 8) and count[401] + count[429] == 120 and valid == 200, f"{dict(count)}, {locally} counted locally, valid client at the same address: {valid}")

    # ---- adaptive
    def alert(edge, status, client="shop-2"):
        body = json.dumps({"version": "4", "alerts": [{"status": status, "labels": {"alertname": g.limits["adaptive"]["alert"], "client_id": client}}]}).encode()
        with urllib.request.urlopen(urllib.request.Request(f"http://127.0.0.1:{edge.http}/internal/alerts", body, {"content-type": "application/json"}), timeout=5) as r:
            return json.loads(r.read())["used"]

    shop2 = idp.token("shop-2", "transactions:submit")
    limit = lambda c: int(c.send("POST", SUBMIT, shop2, order("adaptive"))[1]["x-ratelimit-limit"])  # noqa: E731
    steps = [limit(b), alert(edges[0], "firing"), limit(b), limit(a), alert(edges[1], "resolved"), limit(a), alert(edges[0], "firing", "nobody")]
    check("Limits", "an alert at one gateway halves the limit at both, the end of the alert restores it", steps == [100, 1, 50, 50, 1, 100, 0], steps)
    public = a.send("POST", "/internal/alerts", pay, {})[0]
    check("Limits", "the webhook is not reachable from outside", public == 404, public)

    # ---- circuit breaker
    def rapid(client, n, call):
        statuses, begin = [], time.monotonic()
        for i in range(n):
            statuses.append(call(client, i)[0])
        return collections.Counter(statuses), (time.monotonic() - begin) / n * 1000

    # A person may ask the dashboard 60 times a minute. The circuit is judged every 10 s, so opening and closing take up to
    # 20 s, and one person asking all the time would meet the rate limit first (seen on GitHub). Each call takes the next one.
    people = [idp.token(f"viewer-{i}", "dashboard:read", roles=["dashboard-viewer"]) for i in range(200)]
    turn = itertools.count()
    board = lambda c, _: c.send("GET", "/api/v1/dashboard/metrics", people[next(turn) % len(people)])  # noqa: E731
    analytics.error = grpc.StatusCode.INTERNAL
    ingestion.error = lambda n: grpc.StatusCode.INTERNAL if n % 10 < 7 else None  # 70% of the payments fail
    open_after, begin = None, time.monotonic()
    while time.monotonic() - begin < 25 and open_after is None:
        for i in range(10):
            board(a, i)
            a.send("POST", SUBMIT, pay, order(f"half-{i}"))
        n = len(analytics.seen)
        status, _, body = board(a, 0)
        if status == 503 and len(analytics.seen) == n:
            open_after = time.monotonic() - begin
        time.sleep(0.1)
    check("Circuit breaker", "at 50% errors the dashboard circuit opens: 503 at once, the service is left alone", open_after is not None and body["code"] == 14, f"after {open_after or 0:.1f} s, {body}")
    payments, _ = rapid(a, 200, lambda c, i: c.send("POST", SUBMIT, pay, order(f"open-{i}")))
    check("Circuit breaker", "the circuit for payments stays closed: the good part still gets through", payments[200] == 60 and payments[500] == 140, dict(payments))
    analytics.error, ingestion.error = None, None
    begin = time.monotonic()
    while board(a, 1)[0] != 200 and time.monotonic() - begin < 20:
        time.sleep(0.25)
    closed_after = time.monotonic() - begin
    check("Circuit breaker", "it closes by itself", closed_after < 12, f"{closed_after:.1f} s after the service was well again")
    forget()
    analytics.delay = 0.4
    at_once = g.mesh.pool("analytics")
    many = [Client(edges[0], tls) for _ in range(60)]
    out, _ = rush(many, 60, lambda c, i: board(c, i))
    analytics.delay = 0
    count = collections.Counter(s for s, _, _ in out)
    check("Circuit breaker", f"a slow service gets at most {at_once} calls at once, the others are refused", count[200] <= at_once + 1 and count[503] >= 60 - at_once - 1 and a.send("POST", SUBMIT, pay, order("while-slow"))[0] == 200, dict(count))

    # ---- time added, alone on the machine
    latencies = {}
    direct = grpc.insecure_channel(f"127.0.0.1:{ingestion.port}").unary_unary("/fraud.services.v1.TransactionIngestionService/SubmitTransaction", request_serializer=lambda m: m.SerializeToString(), response_deserializer=ta.SubmitTransactionResponse.FromString)
    message = ingestion.seen[-1][1]
    forget()
    for name, call in (("service alone", lambda i: direct(message)), ("through the gateway", lambda i: a.send("POST", SUBMIT, pay, order(f"time-{i}")))):
        times, failed = [], 0
        for i in range(3500):
            begin = time.perf_counter()
            r = call(i)
            if i >= 500:
                times.append((time.perf_counter() - begin) * 1000)
                failed += isinstance(r, tuple) and r[0] != 200
        latencies[name] = (percentile(times, 50), percentile(times, 99), failed)
    check("Time", "3,000 payments one after the other (MEASURED, laptop)", latencies["through the gateway"][2] <= 30,
          "; ".join(f"{k}: p50 {v[0]:.1f} ms, p99 {v[1]:.1f} ms, {v[2]} not answered" for k, v in latencies.items()))

    # ---- failures of the parts
    forget()
    sh("docker", "pause", redis_name)
    out, took = rush(pool, 200, lambda c, i: c.send("POST", SUBMIT, shop, order(f"paused-{i}")))
    count = collections.Counter(s for s, _, _ in out)
    check("Failure", "Redis hangs: payments go on, each gateway allows its share of the limit", 2 * share <= count[200] <= 2 * share * (1 + took) + 2 and count[200] + count[429] == 200, f"share {share} per second and gateway, {dict(count)} in {took:.2f} s")
    sh("docker", "unpause", redis_name)
    sh("docker", "stop", "-t", "1", redis_name)
    gone = a.send("POST", SUBMIT, pay, order("no-redis"))
    sh("docker", "run", "-d", "--rm", "--name", redis_name, "-p", f"127.0.0.1:{redis_port}:6379", "redis:8")
    begin = time.monotonic()
    while a.send("POST", SUBMIT, pay, order("redis-back"))[1].get("x-ratelimit-limit") != "1000" and time.monotonic() - begin < 40:
        time.sleep(0.5)
    back = time.monotonic() - begin
    check("Failure", "Redis is gone: payments go on; after its return the shared limit counts again", gone[0] == 200 and gone[1]["x-ratelimit-limit"] == "166" and back < 40, f"{back:.1f} s after the restart")
    before = len(ingestion.seen)
    edges[1].guard.terminate()
    edges[1].guard.wait(30)
    closed = b.send("POST", SUBMIT, pay, order("no-guard"))[0]
    check("Failure", "the guard is gone: nothing passes unchecked", closed == 503 and len(ingestion.seen) == before, closed)

    # ---- logs
    logs = "".join(e.logs() + e.log_file.read_text() for e in edges)
    lines = [x for e in edges for x in e.access_log()]
    found = {"card number": PAN in logs, "API key": api_key in logs, "token": pay in logs, "account and correlation id": any(x["correlation_id"] == "order-12345678" and x["account"] == "acquirer-large-1" for x in lines)}
    check("Logs", "one line per request with route, client and correlation id, and no card number, key or token", len(lines) > 4000 and list(found.values()) == [False, False, False, True], f"{len(lines)} lines, found: {found}, example: {next((x for x in lines if x['correlation_id'] == 'order-12345678'), None)}")
    # JSON lines of the log standard (Day 13): the security logger, with the event in its own field
    security = [json.loads(x) for x in edges[0].log_file.read_text().splitlines() if x.startswith("{") and '"log.logger":"security"' in x]
    events = collections.Counter(x.get("event.action") for x in security)
    check("Logs", "refusals are written to the security log", set(events) >= {"client_authentication_failed", "access_denied", "rate_limit_exceeded", "adaptive_rate_limit_tightened"}, dict(events))
finally:
    if "--keep" not in sys.argv:
        for e in edges:
            e.stop()
        subprocess.run(["docker", "rm", "-f", redis_name], capture_output=True)

failures = [r for r in results if not r[2]]
complete = results and results[-1][0] == "Logs"
text = ["# Test of the gateway", "", f"Written by [gateway_test.py](../../samples/gateway/gateway_test.py). Two gateways, each Envoy {g.edge['envoy']['version']} with the generated configuration and a gateway-guard, one Redis, a test identity provider, stand-ins for the services behind. "
        "Only addresses and certificates differ from production. All requests are real HTTPS requests. Times are MEASURED on one laptop.", "", f"**Result: {'passed' if complete and not failures else 'FAILED'}, {len(results)} checks.**", "", "| Part | Check | Result |", "|---|---|---|"]
text += [f"| {group} | {what} | {'passed' if ok else 'FAILED'} |" for group, what, ok, _ in results]
text += ["", "## Time", "", "3,000 payments, one after the other, over one connection. The service behind is a stand-in that answers at once.", "", "| Way | p50 | p99 |", "|---|---|---|"]
text += [f"| {k} | {v[0]:.1f} ms | {v[1]:.1f} ms |" for k, v in latencies.items()]
text += ["", "The budget of the gateway is p50 3 ms, p95 7 ms, p99 10 ms ([latency budget](../03-architecture/latency-budget.md)), a TARGET. On this laptop Envoy runs in a virtual machine and the guard outside of it, so each request crosses that border four times. In the cluster both are in one pod.", "",
         "## Not tested", "", "- The gateway inside the mesh: its sidecar, its public certificate from cert-manager and a real identity provider.", "- Throughput. The test sends what one laptop can send, not 50,000 requests per second.", "- The audit route reaches a stand-in, because audit-compliance is not built yet.", ""]
if complete:
    REPORT.write_text("\n".join(text))
shutil.rmtree(work, ignore_errors=True) if not failures else print("logs:", work)
print(f"{len(results)} checks, {len(failures)} failed")
sys.exit(1 if failures or not complete else 0)
