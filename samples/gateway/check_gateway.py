"""Checks the design of the gateway (Day 11). Run from the repository root.

Compares the sources with each other and with the contracts, then the generated configuration of Envoy with the sources.
Plants mistakes and proves that each of them is found. What only a running gateway can show is in gateway_test.py.
"""
import copy
import datetime
import ipaddress
import os
import re
import sys

import yaml

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from gateway_lib import CLAIMS, Gateway, render  # noqa: E402

WINDOWS = {"s": 1, "min": 60}


def per_second(rate):
    count, window = rate.split("/")
    return int(count) / WINDOWS[window]


def source_findings(g, clients):
    errors, lim, mesh = [], g.limits, g.mesh
    routes = {r["id"]: (r, s, d) for r, s, d in g.all_routes()}

    # tiers [PDF pp.14-15]
    for what, got, want in (("large acquirer", lim["contracts"]["large-acquirer"]["submit"], "1000/s"), ("small merchant", lim["contracts"]["small-merchant"]["submit"], "100/s"), ("address", lim["anonymous"]["per_ip"], "50/min"),
                            ("global", lim["global"], "50000/s"), ("factor", lim["adaptive"]["factor"], 0.5), ("trigger", lim["adaptive"]["fraud_rate_above"], 0.05)):
        if got != want:
            errors.append(f"limits: {what} is {got}, the brief says {want}")
    if set(lim["endpoints"]) != set(routes):
        errors.append(f"limits: endpoints without a limit or a route: {sorted(set(lim['endpoints']) ^ set(routes))}")
    if lim["default_contract"] not in lim["contracts"] or per_second(lim["contracts"][lim["default_contract"]]["submit"]) > 100:
        errors.append("limits: an unknown client gets more than the smallest contract of the brief")
    a = lim["adaptive"]
    if not a["released_below"] < a["fraud_rate_above"] or a["expires_after_s"] < 300:
        errors.append("limits: the adaptive tier flutters, or ends before Alertmanager repeats the alert")
    total = 0
    for rid, e in lim["endpoints"].items():
        if rid not in routes:
            continue
        r, service, _ = routes[rid]
        total += per_second(e["all_clients"])
        peak = mesh.services["transaction-ingestion"]["peak_rps"] if e["kind"] == "submit" else min(mesh.services[service]["peak_rps"], mesh.mesh["traffic"]["rps_by_class"]["admin" if e["kind"] == "write" else "read"])
        if per_second(e["all_clients"]) != peak * mesh.mesh["traffic"]["rate_limit_headroom"]:
            errors.append(f"limits: {rid} lets {e['all_clients']} through, the services are sized for {peak}/s x {mesh.mesh['traffic']['rate_limit_headroom']}")
        person = "oidc_jwt" in r["auth"]["schemes"]
        if person != ("per_person" in e):
            errors.append(f"limits: {rid} needs a limit per person exactly when people may call it")
        if (e["kind"] == "read") != (r["method"] == "GET"):
            errors.append(f"limits: {rid} is counted as {e['kind']}")
        if "oauth2_client_credentials" in r["auth"]["schemes"] and not any(e["kind"] in c for c in lim["contracts"].values()):
            errors.append(f"limits: no contract contains {rid}")
    if total > per_second(lim["global"]):
        errors.append("limits: the endpoints together exceed the global limit")

    # routes
    for rid, (r, service, deadline) in routes.items():
        if r["gateway_retries"] and r["method"] != "GET":
            errors.append(f"routes: {rid} changes something and is retried")
        if not deadline < r["timeout_ms"]:
            errors.append(f"routes: the gateway stops {rid} before the service does")
        if r["gateway_retries"] and not g.rpcs[r["grpc"]].get("retry"):
            errors.append(f"routes: {rid} is retried against its contract")
        if "api_key_legacy" in r["auth"]["schemes"] and rid != "submit-transaction":
            errors.append(f"routes: {rid} accepts an API key")
        if r.get("cache_ttl_s") and (r["method"] != "GET" or r["cache_ttl_s"] != 5 or rid != g.edge["cache"]["route"]):
            errors.append(f"routes: {rid} may not be kept in the cache")
    http = {(c["callee"], c["path"].rstrip("*"), c["scope"], c["timeout_ms"]) for c in mesh.mesh["http_calls"] if c["caller"] == "api-gateway"}
    if {(r["service"], r["prefix"], *r["auth"]["scopes"], r["timeout_ms"] - 100) for r in g.routes["http_routes"]} != http:
        errors.append("routes: the HTTP routes differ from configs/security/mesh.yaml")
    if g.edge["breaker"]["never_opens"] != ["transaction-ingestion"]:
        errors.append("breaker: exactly the payments have no fallback")
    if not g.edge["guard"]["timeout_ms"] > lim["store"]["timeout_ms"] + g.edge["cache"]["timeout_ms"] - 1:
        errors.append("guard: no time is left for the local counters when the store does not answer")

    if not {40, 140, 190} <= set(g.edge["latency_limits_ms"]):
        errors.append("edge: the histogram cannot show the SLA of 50, 150 and 200 ms [PDF p.15] less the 10 ms of the gateway")

    # clients
    seen = set()
    for c in clients["clients"]:
        if c["id"] in seen or not re.fullmatch(r"[a-z0-9-]{3,40}", c["id"]):
            errors.append(f"clients: {c['id']} is double or not a valid name")
        seen.add(c["id"])
        if c["contract"] not in lim["contracts"]:
            errors.append(f"clients: {c['id']} has an unknown contract")
        hours = c.get("access_hours")
        if hours and not (set(hours["days"]) <= set(range(7)) and all(re.fullmatch(r"([01]\d|2[0-3]):[0-5]\d", hours[k]) for k in ("from", "to")) and hours["from"] < hours["to"]):
            errors.append(f"clients: {c['id']} has access hours that do not make sense")
        if "read" in lim["contracts"].get(c["contract"], {}) and "submit" not in lim["contracts"][c["contract"]] and not hours:
            errors.append(f"clients: {c['id']} only reads data and has no access hours")
        key = c.get("api_key")
        if (c["contract"] == "legacy") != bool(key):
            errors.append(f"clients: {c['id']}: API key and the contract legacy belong together")
        if key:
            if not re.fullmatch(r"[0-9a-f]{64}", key["sha256"]):
                errors.append(f"clients: {c['id']} stores something that is not a hash")
            if any(ipaddress.ip_network(n).prefixlen < 24 for n in key["networks"]) or not key["networks"]:
                errors.append(f"clients: the API key of {c['id']} works from too many addresses")
            if not isinstance(key["expires"], datetime.date) or not c.get("markets"):
                errors.append(f"clients: {c['id']} has no end date or no market")
    return errors


def envoy_findings(g, text):
    errors, doc = [], yaml.safe_load(text)
    listeners = {x["name"]: x for x in doc["static_resources"]["listeners"]}
    clusters = {c["name"]: c for c in doc["static_resources"]["clusters"]}
    chain = listeners["public"]["filter_chains"][0]
    tls = chain["transport_socket"]["typed_config"]
    hcm = chain["filters"][0]["typed_config"]
    filters = {f["name"]: f for f in hcm["http_filters"]}
    if tls["common_tls_context"]["tls_params"]["tls_minimum_protocol_version"] != "TLSv1_3":
        errors.append("envoy: TLS below 1.3 is accepted [PDF p.14]")
    if list(filters) != [CLAIMS, "guard", "answer-cache", "envoy.filters.http.grpc_json_transcoder", "envoy.filters.http.router"]:
        errors.append("envoy: filters are missing or in another order")
        return errors
    if filters["guard"]["typed_config"]["failure_mode_allow"] or filters["guard"].get("disabled"):
        errors.append("envoy: a request passes when the guard does not answer")
    if not hcm["use_remote_address"] or hcm["xff_num_trusted_hops"]:
        errors.append("envoy: a client can choose its own address")
    if not hcm["normalize_path"] or hcm["path_with_escaped_slashes_action"] != "REJECT_REQUEST":
        errors.append("envoy: two spellings of one path")
    jwt, want = filters[CLAIMS]["typed_config"]["providers"]["identity-provider"], g.mesh.mesh["istio"]["jwt"]
    if (jwt["issuer"], jwt["audiences"], jwt["require_expiration"]) != (want["issuer"], [want["audience"]], True):
        errors.append("envoy: tokens are checked against another issuer or audience than in the mesh")
    if re.search(r"%REQ\(:PATH|%REQ\(X-ENVOY-ORIGINAL-PATH|AUTHORIZATION|X-API-KEY|%PATH", str(hcm["access_log"]).upper()):
        errors.append("envoy: the access log can contain secrets or card numbers")
    if doc["admin"]["address"]["socket_address"]["address"] != "127.0.0.1" or {m["match"]["path"] for m in listeners["stats"]["filter_chains"][0]["filters"][0]["typed_config"]["route_config"]["virtual_hosts"][0]["routes"]} != {"/stats/prometheus", "/ready"}:
        errors.append("envoy: the administration of Envoy is reachable from outside")
    routes = {r["name"]: r for r in hcm["route_config"]["virtual_hosts"][0]["routes"]}
    for r, service, deadline in g.all_routes():
        x = routes.pop(r["id"], None)
        if not x or x["route"]["cluster"] != service or x["route"]["timeout"] != f"{r['timeout_ms'] / 1000:g}s":
            errors.append(f"envoy: {r['id']} goes to another service or has another timeout")
            continue
        if x["route"].get("retry_policy", {}).get("num_retries", 0) != r["gateway_retries"]:
            errors.append(f"envoy: {r['id']} has other retries")
        if "grpc" in r and x["request_headers_to_add"][0]["header"]["value"] != f"{deadline}m":
            errors.append(f"envoy: {r['id']} tells the service another deadline")
        if ("answer-cache" in x.get("typed_per_filter_config", {})) != bool(r.get("cache_ttl_s")):
            errors.append(f"envoy: cache of {r['id']}")
        o = clusters[service]["outlier_detection"]
        opens = service not in g.edge["breaker"]["never_opens"]
        if (o["enforcing_failure_percentage"], o["always_eject_one_host"]) != (100 if opens else 0, opens) or o["failure_percentage_threshold"] != g.breaker["failure_rate_percent"]:
            errors.append(f"envoy: wrong circuit breaker for {service}")
        if clusters[service]["circuit_breakers"]["thresholds"][0]["max_requests"] != g.mesh.pool(service):
            errors.append(f"envoy: {service} gets more calls at once than the mesh allows")
    if routes:
        errors.append(f"envoy: routes without a source: {sorted(routes)}")
    return errors


def findings(g, clients, text):
    return source_findings(g, clients) + envoy_findings(g, text)


def change(where, value):
    """Sets a value deep in the sources, for example ("limits", "global")."""
    def apply(g, clients):
        target = {"limits": g.limits, "routes": g.routes, "edge": g.edge, "clients": clients}[where[0]]
        for step in where[1:-1]:
            target = target[step]
        target[where[-1]] = value
    return apply


SOURCE_MISTAKES = [
    ("small merchants get ten times their limit", ("limits", "contracts", "small-merchant", "submit"), "1000/s"),
    ("limit per address above the brief", ("limits", "anonymous", "per_ip"), "500/min"),
    ("more payments than the services are sized for", ("limits", "endpoints", "submit-transaction", "all_clients"), "20000/s"),
    ("global limit below the endpoints", ("limits", "global"), "5000/s"),
    ("an unknown client gets the largest contract", ("limits", "default_contract"), "large-acquirer"),
    ("the adaptive tier flutters", ("limits", "adaptive", "released_below"), 0.06),
    ("the adaptive tier ends too early", ("limits", "adaptive", "expires_after_s"), 60),
    ("a write is counted as a read", ("limits", "endpoints", "create-rule", "kind"), "read"),
    ("payments are retried", ("routes", "routes", 0, "gateway_retries"), 1),
    ("the gateway stops before the service", ("routes", "routes", 0, "timeout_ms"), 140),
    ("an API key opens the cases", ("routes", "routes", 2, "auth", "schemes"), ["oidc_jwt", "api_key_legacy"]),
    ("a list of cases is cached", ("routes", "routes", 2, "cache_ttl_s"), 5),
    ("the circuit for payments can open", ("edge", "breaker", "never_opens"), []),
    ("a partner that reads data has no access hours", ("clients", "clients", 2, "access_hours"), None),
    ("the histogram jumps over the SLA", ("edge", "latency_limits_ms"), [50, 100, 250]),
    ("an API key works from everywhere", ("clients", "clients", 3, "api_key", "networks"), ["0.0.0.0/0"]),
    ("an API key is stored in clear text", ("clients", "clients", 3, "api_key", "sha256"), "my-secret-key"),
]
ENVOY_MISTAKES = [
    ("TLS 1.2", "tls_minimum_protocol_version: TLSv1_3", "tls_minimum_protocol_version: TLSv1_2"),
    ("open when the guard is gone", "failure_mode_allow: false", "failure_mode_allow: true"),
    ("trust in X-Forwarded-For", "xff_num_trusted_hops: 0", "xff_num_trusted_hops: 1"),
    ("another audience", "- fraud-api", "- other-api"),
    ("path in the access log", "route: '%ROUTE_NAME%'", "route: '%REQ(:PATH)%'"),
    ("administration for everybody", "path: /ready", "prefix: /\n                  path: /"),
    ("escaped slashes", "path_with_escaped_slashes_action: REJECT_REQUEST", "path_with_escaped_slashes_action: KEEP_UNCHANGED"),
    ("retry of a payment", "timeout: 0.18s", "timeout: 0.18s\n                  retry_policy: {num_retries: 1}"),
    ("another breaker", "failure_percentage_threshold: 50", "failure_percentage_threshold: 90"),
]


def main():
    clients = yaml.safe_load(open("configs/gateway/clients.yaml"))
    with open("configs/gateway/envoy.yaml") as f:
        text = f.read()
    errors = findings(Gateway(), clients, text)
    for name, where, value in SOURCE_MISTAKES:
        g, c = Gateway(), copy.deepcopy(clients)
        change(where, value)(g, c)
        if not set(source_findings(g, c)) - set(errors):
            errors.append(f"self-test: '{name}' was not found")
    for name, old, new in ENVOY_MISTAKES:
        if old not in text:
            errors.append(f"self-test: '{name}' cannot be planted")
        elif not set(envoy_findings(Gateway(), text.replace(old, new))) - set(errors):
            errors.append(f"self-test: '{name}' was not found")
    if render(Gateway())["configs/gateway/envoy.yaml"] != text:
        errors.append("envoy.yaml: not generated from the current sources")
    for e in errors:
        print("FAIL", e)
    if errors:
        sys.exit(1)
    g = Gateway()
    print(f"gateway OK: {len(g.all_routes())} routes, {len(g.limits['contracts'])} contracts, 5 tiers; {len(SOURCE_MISTAKES) + len(ENVOY_MISTAKES)} planted mistakes found")


if __name__ == "__main__":
    main()
