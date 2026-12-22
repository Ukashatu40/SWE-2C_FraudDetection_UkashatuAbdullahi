"""Checks the security design (Day 10). It reads the generated policies as an attacker would: what do they allow?

  1. The Istio policies allow exactly the calls of the gRPC contracts, for every pair of service and method.
  2. The network policies open exactly the connections of the matrix, seen from both ends.
  3. Kafka permissions equal the producers and consumers of configs/kafka/topics.yaml.
  4. Only the services named in configs/security/data-protection.yaml can read a key.
  5. Strict mutual TLS, deny by default, no second retry layer, timeouts above the deadline of the application.
  6. Legal statements have a source and a date, every personal field of the contracts has a class, and PCI DSS is complete.
  7. The check itself works: sixteen deliberate mistakes must each be found.

Usage (repository root): python samples/security/check_security.py   Needs: pip install pyyaml. Exit code 1 on a failure.
"""
import copy
import glob
import os
import re
import sys
import yaml

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from security_lib import Model, load, vault_rules  # noqa: E402


def read_files():
    files = {}
    for pattern in ("configs/istio/**/*.yaml", "configs/kubernetes/**/*.yaml", "configs/kafka/acls.yaml", "configs/vault/**/*"):
        for path in glob.glob(pattern, recursive=True):
            if os.path.isfile(path):
                files[path] = open(path).read()
    return files


def parse(files):
    docs = []
    for path, text in files.items():
        if path.startswith(("configs/istio", "configs/kubernetes")):
            docs += [d for d in yaml.safe_load_all(text) if d]
    return docs


# ---- what Istio allows
def istio_allows(docs, namespace, app, principal, path, port, scopes, method="POST"):
    policies = [d for d in docs if d["kind"] == "AuthorizationPolicy" and (d["metadata"]["namespace"] in (namespace, "istio-system"))]
    policies = [p for p in policies if "selector" not in p["spec"] or p["spec"]["selector"]["matchLabels"].get("app") == app]
    if not policies:
        return True  # Istio allows everything when no policy applies
    for p in policies:
        for rule in p["spec"].get("rules", []):
            if matches(rule, principal, path, port, scopes, method):
                return True
    return False


def like(pattern, value):
    return pattern in ("*", value) or (pattern.endswith("*") and value.startswith(pattern[:-1])) or (pattern.startswith("*") and value.endswith(pattern[1:]))


def matches(rule, principal, path, port, scopes, method):
    def any_like(patterns, value):
        return patterns is None or any(like(str(p), value) for p in patterns)
    if "from" in rule and not any(any_like(f["source"].get("principals"), principal) for f in rule["from"]):
        return False
    if "to" in rule and not any(any_like(t["operation"].get("paths"), path) and any_like(t["operation"].get("ports"), str(port)) and any_like(t["operation"].get("methods"), method)
                                and "hosts" not in t["operation"] for t in rule["to"]):
        return False
    return all(w["key"] != "request.auth.claims[scope]" or set(w["values"]) & set(scopes) for w in rule.get("when", []))


# ---- what the network allows
def network_allows(docs, src_ns, src, dst_ns, dst, port):
    def selects(p, ns, app):
        sel = p["spec"]["podSelector"]
        return p["metadata"]["namespace"] == ns and (not sel or sel["matchLabels"]["app"] == app)

    def side(direction, key, ns, app, other_ns, other):
        rules, isolated = [], False
        for p in docs:
            if p["kind"] == "NetworkPolicy" and selects(p, ns, app) and direction in p["spec"]["policyTypes"]:
                isolated = True
                rules += p["spec"].get(direction.lower(), [])
        if not isolated:
            return True
        for r in rules:
            peers = r.get(key)
            peer_ok = peers is None or any((x.get("namespaceSelector", {}).get("matchLabels", {}).get("kubernetes.io/metadata.name") == other_ns) and x.get("podSelector", {}).get("matchLabels", {}).get("app") == other for x in peers)
            if peer_ok and any(q["port"] == port for q in r["ports"]):
                return True
        return False
    return side("Egress", "to", src_ns, src, dst_ns, dst) and side("Ingress", "from", dst_ns, dst, src_ns, src)


def findings(m, files):
    errors, docs = [], parse(files)
    services = list(m.services)
    by_kind = lambda kind: [d for d in docs if d["kind"] == kind]  # noqa: E731

    # 1. every service against every method
    wanted = {(c["caller"], c["callee"], c["path"]): c for c in m.calls}
    paths = sorted({(c["callee"], c["path"], c["port"], c["methods"][0]) for c in m.calls})
    for caller in services + ["stranger"]:
        principal = m.principal(caller) if caller != "stranger" else "shieldpay.internal/ns/default/sa/default"
        for callee, path, port, method in paths:
            call = wanted.get((caller, callee, path))
            real = path.replace("*", "entries")
            all_scopes = {c["scope"] for c in m.calls if c["scope"]}
            got = istio_allows(docs, m.namespace(callee), callee, principal, real, m.port(port), all_scopes, method)
            if got != bool(call):
                errors.append(f"istio: {caller} -> {callee}{path} is {'allowed' if got else 'refused'}, the contracts say {'allowed' if call else 'refused'}")
            if call and call["scope"] and istio_allows(docs, m.namespace(callee), callee, principal, real, m.port(port), all_scopes - {call["scope"]}, method):
                errors.append(f"istio: {callee}{path} does not need the scope {call['scope']}")
    if istio_allows(docs, "fraud-decision", "rule-engine", m.principal("notification"), "/fraud.services.v1.RuleEngineService/Evaluate", 9090, set()):
        errors.append("istio: notification can call the rule engine, the example that the brief forbids (p.14)")

    gate, who = m.namespace("api-gateway"), {n: f"shieldpay.internal/ns/monitoring/sa/{n}" for n in ("prometheus", "alertmanager")}
    for principal in [*who.values(), *(m.principal(s) for s in services), "shieldpay.internal/ns/default/sa/default"]:
        for path, port, method, allowed in (("/internal/alerts", 8080, "POST", "alertmanager"), ("/actuator/prometheus", 8080, "GET", "prometheus"), ("/stats/prometheus", 8082, "GET", "prometheus"), ("/actuator/env", 8080, "GET", None)):
            if istio_allows(docs, gate, "api-gateway", principal, path, port, set(), method) != (principal == who.get(allowed)):
                errors.append(f"istio: wrong answer for {principal} at {path} of the gateway")
    for app in ("prometheus", "alertmanager", "grafana"):
        for port, allowed in ((8080, ("prometheus", "alertmanager")), (8082, ("prometheus",))):
            if network_allows(docs, "monitoring", app, gate, "api-gateway", port) != (app in allowed):
                errors.append(f"network: {app} -> api-gateway:{port} is wrong")

    # the detection probe: one method of one service
    probe, pairs_seen = m.mesh["platform"]["detection_probe"], 0
    for callee, path, port, method in paths:
        allowed = path == probe["calls"]
        pairs_seen += allowed
        real = path.replace("*", "entries")
        if istio_allows(docs, m.namespace(callee), callee, "shieldpay.internal/ns/monitoring/sa/detection-probe", real, m.port(port), {c["scope"] for c in m.calls if c["scope"]}, method) != allowed:
            errors.append(f"istio: wrong answer for the detection probe at {callee}{path}")
    if pairs_seen != 1:
        errors.append(f"mesh: the detection probe calls {probe['calls']}, which is not in the contracts")
    for s in services:
        for app, port, allowed in (("detection-probe", 9090, m.probed(s)), ("detection-probe", 8080, False), ("prometheus", 9090, False), ("prometheus", 8080, True)):
            if network_allows(docs, "monitoring", app, m.namespace(s), s, port) != allowed:
                errors.append(f"network: {app} -> {s}:{port} is wrong")

    # 2. connections, from both ends
    pairs = {(c["caller"], c["callee"], m.port(c["port"])) for c in m.calls}
    for a in services:
        for b in services:
            for port in m.mesh["ports"].values():
                if a != b and network_allows(docs, m.namespace(a), a, m.namespace(b), b, port) != ((a, b, port) in pairs):
                    errors.append(f"network: {a} -> {b}:{port} does not match the matrix")
        own = {s for s, _ in m.store_names(a)}
        for b in services:
            for store, port in m.store_names(b):
                if network_allows(docs, m.namespace(a), a, "fraud-data", store, port) != (store in own):
                    errors.append(f"network: {a} -> {store} does not match the matrix")

    # 3. Kafka
    acls = {u["principal"].split("=")[1]: u["allow"] for u in yaml.safe_load(files["configs/kafka/acls.yaml"])["users"]}
    if {op for r in acls["kafka-exporter"] for op in r["operations"]} != {"Describe"}:
        errors.append("kafka: the exporter may do more than describe")
    for app, allowed in (("kafka-exporter", True), ("prometheus", False), ("detection-probe", False)):
        if network_allows(docs, "monitoring", app, m.mesh["zones"]["data"]["namespace"], m.mesh["kafka"]["app"], m.mesh["kafka"]["port"]) != allowed:
            errors.append(f"network: {app} -> kafka is wrong")
    for t in m.topics["topics"]:
        for op, expected in (("Write", set(t["producers"])), ("Read", {c["service"] for c in t["consumers"]})):
            got = {s for s, rules in acls.items() if any(r.get("topic") in (t["name"], "*") and op in r["operations"] for r in rules)}
            if got != expected:
                errors.append(f"kafka: {op} on {t['name']} is allowed for {sorted(got)}, the contract says {sorted(expected)}")

    # 4. Vault
    for k in m.data["keys"]:
        if k["vault"]["engine"] not in ("kv", "transit"):
            continue
        path = k["vault"]["path"]
        got = {s for s in services if re.search(rf'path "(secret/data|transit/\w+)/{re.escape(path)}[/"]', files[f"configs/vault/policies/{s}.hcl"])}
        if got != set(k["readers"]):
            errors.append(f"vault: {k['id']} can be used by {sorted(got)}, data-protection.yaml names {sorted(k['readers'])}")
    for name, text in files.items():
        if name.endswith(".hcl"):
            body = "\n".join(line.split("#")[0] for line in text.splitlines())
            if re.search(r'path "[^"]*\*"', body.replace('/audit-signing/*"', '"')) or '"sudo"' in body or '"root"' in body:
                errors.append(f"vault: {name} has a wildcard or a root right")
            if "key-custodian" in name and ("secret/data" in body or "transit/decrypt" in body or "export" in body):
                errors.append("vault: the key custodians can read or use a key")

    # 5. mesh settings
    for p in by_kind("PeerAuthentication"):
        if p["spec"].get("mtls", {}).get("mode") != "STRICT" or "portLevelMtls" in p["spec"]:
            errors.append(f"mtls: {p['metadata']['namespace']}/{p['metadata']['name']} is not strict")
    if not any(p["metadata"]["namespace"] == "istio-system" and "selector" not in p["spec"] for p in by_kind("PeerAuthentication")):
        errors.append("mtls: no policy for the whole mesh")
    if not any(p["metadata"]["namespace"] == "istio-system" and p["spec"] == {} for p in by_kind("AuthorizationPolicy")):
        errors.append("istio: nothing denies by default")
    deadlines = {c["path"]: c["deadline_ms"] for c in m.calls}
    seen = set()
    for v in by_kind("VirtualService"):
        for route in v["spec"].get("http", []):
            uri = route["match"][0]["uri"]
            path = uri.get("exact") or uri["prefix"] + "*"
            seen.add(path)
            if route.get("retries", {}).get("attempts") != 0:
                errors.append(f"retries: the mesh retries {path} on top of the application")
            if int(route["timeout"].removesuffix("ms")) <= deadlines[path]:
                errors.append(f"timeout: the mesh stops {path} before the application does")
            if sum(r.get("weight", 100) for r in route["route"]) != 100:
                errors.append(f"release: the shares of {path} do not add up to 100")
            if "rule-engine" in v["metadata"]["name"] and len(route["route"]) != 1:
                errors.append(f"release: {path} splits calls between two rule sets, blue-green is all or nothing [PDF p.17]")
    if seen != set(deadlines):
        errors.append(f"routes: differ from the contracts: {sorted(seen ^ set(deadlines))}")
    for s in services:
        if s == "api-gateway":
            continue
        rule = next((d for d in by_kind("DestinationRule") if d["metadata"]["name"] == s), None)
        if not rule or rule["spec"]["trafficPolicy"]["tls"]["mode"] != "ISTIO_MUTUAL":
            errors.append(f"tls: no mutual TLS towards {s}")
        elif not {"connectionPool", "outlierDetection"} <= set(rule["spec"]["trafficPolicy"]):
            errors.append(f"traffic: no pool or outlier detection for {s}")

    # 6. documents
    errors += data_findings(m)
    return errors


FAMILIES = {str(i) for i in range(1, 13)}


def data_findings(m):
    errors, d = [], m.data
    for name, s in d["sources"].items():
        if not s.get("url", "").startswith("https://") or not s.get("read"):
            errors.append(f"sources: {name} has no address or no date")
    text = open("configs/security/data-protection.yaml").read()
    for ref in re.findall(r"\[(rbi-\w+|gdpr-\d+|edpb-\w+|fiu|dpdp)[^\]]*\]", text):
        if ref not in d["sources"]:
            errors.append(f"sources: {ref} is not listed")
    for r in d["retention"]:
        if not re.match(r"LAW \w+|PDF p\.\d+|ASSUMED", r["basis"]):
            errors.append(f"retention: {r['store']} has no basis")
    owners = {r["owner"] for r in d["retention"]}
    for s, v in m.services.items():
        if any(x in ("postgres", "timescaledb", "neo4j", "redis-features") for x in v.get("stores", [])) and s not in owners | {"rule-engine", "reference-data"}:
            errors.append(f"retention: no period for the data of {s}")
    for k in d["keys"]:
        if not (k["period_days"] and k["rotation"] and k["if_leaked"]):
            errors.append(f"keys: {k['id']} has no period, rotation or plan for a leak")
    # every field that looks personal has a tag in the contracts
    for path in glob.glob("api-specs/protobuf/fraud/**/*.proto", recursive=True):
        for n, line in enumerate(open(path), 1):
            field = re.match(r"\s*(?:optional |repeated )?string (\w*(?:pan|vpa|phone|email|ip_address|_hash|line1|line2|network_token|payment_account_reference)\w*) = \d+;(.*)", line)
            if field and not re.search(r"\[(PCI|PII|PSEUDONYM)\]", field[2]):
                errors.append(f"data map: {path}:{n} {field[1]} has no class")
    pci = load("configs/security/pci-dss.yaml")
    got = {str(r["id"]).split(".")[0] for r in pci["requirements"]}
    if got != FAMILIES:
        errors.append(f"pci: families without an entry: {sorted(FAMILIES - got)}")
    for r in pci["requirements"]:
        if r["state"] not in ("built", "designed", "open", "outside"):
            errors.append(f"pci: {r['id']} has an unknown state")
        for e in r.get("evidence", []):
            if not os.path.exists(e):
                errors.append(f"pci: {r['id']} names {e}, which does not exist")
        if r["state"] == "built" and not r.get("evidence"):
            errors.append(f"pci: {r['id']} is called built without evidence")
    return errors


def mistakes():
    """(name, file, old, new): each must be found."""
    re_file, ns = "configs/istio/services/rule-engine.yaml", "configs/kubernetes/network-policies/"
    risk = "- shieldpay.internal/ns/fraud-decision/sa/risk-scoring"
    return [
        ("notification may call the rule engine", re_file, risk, risk + "\n        - shieldpay.internal/ns/fraud-business/sa/notification"),
        ("any identity may call the rule engine", re_file, risk, "- '*'"),
        ("whole namespace instead of one service", re_file, risk, "- shieldpay.internal/ns/fraud-decision/*"),
        ("all methods instead of one", re_file, "- /fraud.services.v1.RuleEngineService/Evaluate\n        ports", "- /*\n        ports"),
        ("any identity may change the limits of the gateway", "configs/istio/02-gateway.yaml", "- shieldpay.internal/ns/monitoring/sa/alertmanager", "- '*'"),
        ("the whole monitoring zone reaches the gateway", ns + "fraud-edge.yaml", "app: alertmanager", "app: grafana"),
        ("the detection probe may call the rule engine too", re_file, risk, risk + "\n        - shieldpay.internal/ns/monitoring/sa/detection-probe"),
        ("the detection probe reaches another engine", ns + "fraud-decision.yaml", "app: detection-probe", "app: grafana"),
        ("caller removed", re_file, risk, "- shieldpay.internal/ns/fraud-decision/sa/nobody"),
        ("scope not checked", re_file, "      - rules:write", "      - rules:read\n      - rules:write"),
        ("plain text accepted", "configs/istio/01-mesh-security.yaml", "mode: STRICT", "mode: PERMISSIVE"),
        ("nothing denied by default", "configs/istio/01-mesh-security.yaml", "spec: {}", "spec:\n  rules:\n  - {}"),
        ("mesh retries", re_file, "attempts: 0", "attempts: 2"),
        ("mesh stops before the application", re_file, "timeout: 33ms", "timeout: 30ms"),
        ("two rule sets at once", re_file, "          number: 9090\n  - name: CreateRule", "          number: 9090\n      weight: 50\n    - destination:\n        host: rule-engine-preview.fraud-decision.svc.cluster.local\n      weight: 50\n  - name: CreateRule"),
        ("no mutual TLS towards a service", re_file, "mode: ISTIO_MUTUAL", "mode: DISABLE"),
        ("database open for another service", ns + "fraud-data.yaml", "app: risk-scoring", "app: rule-engine"),
        ("network closed for a real call", ns + "fraud-decision.yaml", "app: feature-store\n    ports", "app: nobody\n    ports"),
        ("the exporter may read messages", "configs/kafka/acls.yaml", "  - topic: '*'\n    operations:\n    - Describe", "  - topic: '*'\n    operations:\n    - Read"),
        ("wrong service may write decisions", "configs/kafka/acls.yaml", "- topic: fraud.rules.evaluations", "- topic: fraud.decisions"),
        ("rule engine can read the card key", "configs/vault/policies/rule-engine.hcl", "pki-kafka/issue/rule-engine", "secret/data/identity/card"),
    ]


def main():
    m, files = Model(), read_files()
    errors = findings(m, files)
    for name, path, old, new in mistakes():
        broken = dict(files)
        if old not in files[path]:
            errors.append(f"self-test: '{name}' cannot be planted in {path}")
            continue
        broken[path] = files[path].replace(old, new)
        if not set(findings(copy.copy(m), broken)) - set(errors):
            errors.append(f"self-test: '{name}' was not found")
    for e in errors:
        print("FAIL", e)
    if errors:
        sys.exit(1)
    paths = len({(c["callee"], c["path"]) for c in m.calls})
    print(f"security OK: {len(m.services) + 1} identities x {paths} methods, {len(m.calls)} allowed; {len(m.data['keys'])} keys; {sum(len(vault_rules(m, s)) for s in m.services)} Vault rights; {len(mistakes())} planted mistakes found")


if __name__ == "__main__":
    main()
