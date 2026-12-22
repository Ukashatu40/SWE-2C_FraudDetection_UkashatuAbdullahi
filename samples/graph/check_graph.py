"""Check the graph design against the brief, the event design and the service. Run from the repository root.

Proves with broken copies that the checks can fail. The queries themselves run in sample_queries.py and in the Java tests.
"""
import copy
import pathlib
import re
import sys

import yaml

from graph_lib import GRAPH, cypher, queries_fingerprint, study_fingerprint

NODES = {  # [PDF p.33]
    "Card": "card_hash bin issuer product_type created_at", "Account": "account_id type status opened_at", "Customer": "customer_hash risk_tier", "Device": "device_fingerprint os browser first_seen",
    "IPAddress": "ip_hash country city is_vpn is_proxy is_tor", "PhoneNumber": "phone_hash carrier country", "Email": "email_hash domain disposable", "PhysicalAddress": "address_hash city state country zip",
    "Merchant": "merchant_id mcc name risk_category"}
EDGES = {  # [PDF pp.33, 34]
    "TRANSACTED_WITH": "timestamp amount channel", "SHARED_DEVICE": "first_shared_at last_shared_at", "SHARED_ADDRESS": "relationship_type", "SAME_BENEFICIARY": "transfer_count", "LINKED_ACCOUNT": "link_type",
    "USED_IP": "timestamp session_duration", "REGISTERED_PHONE": "registration_date", "REGISTERED_EMAIL": "registration_date"}
SERVICE = pathlib.Path("samples/platform/graph-analysis/src/main")


def load(path):
    return yaml.safe_load(pathlib.Path(path).read_text(encoding="utf-8"))


def first_document(path):
    """The settings of the service; documents for profiles (upkeep) follow it."""
    return next(yaml.safe_load_all(pathlib.Path(path).read_text(encoding="utf-8")))


def collect():
    files = {f"{d}/{p.stem}": cypher(f"{d}/{p.stem}") for d in ("queries", "templates", "updates") for p in sorted((GRAPH / d).glob("*.cypher"))}
    app = (SERVICE / "java/com/shieldpay/fraud/graphanalysis/GraphAnalysisApplication.java").read_text(encoding="utf-8")
    metrics = (SERVICE / "java/com/shieldpay/fraud/graphanalysis/adapter/out/metrics/MicrometerGraphObserver.java").read_text(encoding="utf-8")
    return {"schema": load(GRAPH / "schema.yaml"), "policy": load(GRAPH / "policy.yaml"), "files": files, "topics": load("configs/kafka/topics.yaml"), "rpc": load("configs/grpc/service-policies.yaml"),
            "consumers": set(re.findall(r'new GraphConsumer<>\(servers, "([^"]+)", "([^"]+)"', app)), "settings": first_document(SERVICE / "resources/application.yaml"), "scoring": load("configs/risk-scoring/policy.yaml"),
            "ids": set(re.findall(r"// (G[QT]-\d\d)", "".join(p.read_text(encoding="utf-8") for p in GRAPH.rglob("*.cypher")))), "metrics": metrics}


def problems(c):
    e = []
    need = lambda ok, text: None if ok else e.append(text)  # noqa: E731
    s, p = c["schema"], c["policy"]
    for label, names in NODES.items():
        missing = set(names.split()) - set(s["nodes"].get(label, {}).get("properties", {}))
        need(not missing, f"node {label} of p.33 misses {missing}")
    edges = {x["type"]: x for x in s["edges"]}
    for kind, names in EDGES.items():
        missing = set(names.split()) - set(edges.get(kind, {}).get("properties", {}))
        need(not missing, f"edge {kind} of p.33 misses {missing}")
    for label, n in s["nodes"].items():
        need(n["key"] in n["properties"], f"the key of {label} is not one of its properties")
    for x in s["edges"]:
        need(x["first"] in x["properties"] and x.get("last", x["first"]) in x["properties"], f"{x['type']}: first or last is not a property")
        need("last" in x or x["prune"] == "owner", f"{x['type']} has no time of the last event, so it cannot be pruned by age")
        for pair in x["pairs"]:
            need(set(pair.split(" -> ")) <= set(s["nodes"]), f"{x['type']}: unknown node in {pair}")
    for i in s["indexes"]:
        owner = s["nodes"].get(i["target"]) or edges.get(i["target"]) or {"properties": {}}
        need(i["property"] in owner["properties"], f"index {i['name']} is on a property that does not exist")
    need(any(i["kind"] == "fulltext" and i["target"] == "Merchant" for i in s["indexes"]), "p.34 asks for a full-text index on the merchant name")

    known = set(s["nodes"]) | set(edges) | set(s["technical_nodes"])
    for name, text in c["files"].items():
        used = {t for t in re.findall(r"[:|]([A-Z]\w+)", re.sub(r"'[^']*'", "''", text))}
        need(used <= known, f"{name}.cypher uses {used - known}, which the schema does not have")
    need(len([i for i in c["ids"] if i.startswith("GQ")]) >= 5, "p.34 asks for at least 5 query patterns")

    templates = p["templates"]
    need(len(templates) >= 3, "p.12 asks for at least 3 templates")
    need({t["file"] for t in templates.values()} == {n.split("/")[1] for n in c["files"] if n.startswith("templates/")}, "the template files and the policy do not match")
    for i, t in templates.items():
        need(f"'{i}' AS template" in c["files"].get(f"templates/{t['file']}", ""), f"{t['file']}.cypher does not return {i}")
    need(set(p["lookup"]["public_above"]) <= set(NODES), "a limit for an unknown node type")
    need((p["lookup"]["growth"]["days"], p["lookup"]["growth"]["more_than"]) == (7, 10), "growth means more than 10 new connections in 7 days [PDF p.11]")
    need(p["retention"]["days"] == 180, "edges are removed after 180 days [PDF p.34]")
    hops = p["score"]["hops"]
    need(hops == sorted(hops, reverse=True), "more distance must not mean more risk [PDF p.11]")
    need(0 < p["communities"]["modularity_at_least"] < 1 and 0 < p["communities"]["conductance_at_most"] < 1, "the limits for communities are missing [PDF p.11]")

    designed = {(t["name"], g["group"]) for t in c["topics"]["topics"] for g in t.get("consumers", []) if g["service"] == "graph-analysis"}
    need(designed == c["consumers"], f"topics.yaml and the service have different consumers: {designed ^ c['consumers']}")
    rpc = next(r for r in c["rpc"]["rpcs"] if r["rpc"].endswith("GraphAnalysisService/AnalyseRelationships"))
    need(int(str(c["settings"]["graph-analysis"]["read-timeout"]).removesuffix("ms")) < rpc["deadline_ms"], "the database must give up before the caller does")
    need('"graph_update_lag"' in c["metrics"], "the age of the graph is not measured (consistency register CR-01)")
    need(c["scoring"]["engines"]["graph"]["enabled"], "the scoring policy does not use the graph")
    _, one_step, two_steps = (1000 * h for h in c["policy"]["score"]["hops"])
    need(two_steps < c["scoring"]["minimum"]["graph_step_up_from"] <= one_step, "one step from a fraudster must demand a step-up, two steps must not (ADR-015, point 7)")
    return e


config = collect()
found = problems(config)
for path, value, script in (("docs/08-graph/queries.md", queries_fingerprint(), "samples/graph/sample_queries.py"), ("docs/08-graph/graph-study.md", study_fingerprint(), "samples/platform/graph-study.sh")):
    if f"`{value}`" not in pathlib.Path(path).read_text(encoding="utf-8"):
        found.append(f"{path} is older than the configuration; run {script}")

broken = {
    "a missing node property": lambda c: c["schema"]["nodes"]["Device"]["properties"].pop("browser"),
    "a missing edge type": lambda c: c["schema"]["edges"].pop(),
    "an edge between unknown nodes": lambda c: c["schema"]["edges"][0].update(pairs=["Card -> Shop"]),
    "an edge that can never be pruned": lambda c: c["schema"]["edges"][1].pop("last"),
    "an index on nothing": lambda c: c["schema"]["indexes"][0].update(property="merchant_name"),
    "a query with a wrong label": lambda c: c["files"].update({"queries/x": "MATCH (n:Telephone) RETURN n"}),
    "a template without a file": lambda c: c["policy"]["templates"]["GT-01"].update(file="triangle"),
    "two swapped templates": lambda c: (c["policy"]["templates"]["GT-01"].update(file="device-farm"), c["policy"]["templates"]["GT-04"].update(file="triangulation")),
    "another growth window": lambda c: c["policy"]["lookup"]["growth"].update(days=30),
    "a retention of one year": lambda c: c["policy"]["retention"].update(days=365),
    "more risk at a larger distance": lambda c: c["policy"]["score"].update(hops=[0.5, 0.8, 0.9]),
    "a consumer that is not designed": lambda c: c["consumers"].add(("fraud.decisions", "graph-analysis.x")),
    "a read timeout above the deadline": lambda c: c["settings"]["graph-analysis"].update({"read-timeout": "50ms"}),
    "a graph that nobody uses": lambda c: c["scoring"]["engines"]["graph"].update(enabled=False),
    "a fraudster's device without a step-up": lambda c: c["policy"]["score"].update(hops=[0.95, 0.75, 0.6]),
}
base = copy.deepcopy(config)
base["scoring"]["engines"]["graph"]["enabled"] = True
for name, change in broken.items():
    sample = copy.deepcopy(base)
    change(sample)
    if len(problems(sample)) <= len(problems(base)):
        found.append(f"the checks do not notice {name}")
for f in found:
    print("ERROR", f)
print(f"{len(config['schema']['nodes'])} node types, {len(config['schema']['edges'])} edge types, {len(config['files'])} Cypher files, {len(broken)} broken samples")
print("All graph checks passed." if not found else f"{len(found)} PROBLEMS")
sys.exit(bool(found))
