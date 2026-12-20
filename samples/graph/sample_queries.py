"""Run every query of configs/graph on a small readable graph and write docs/08-graph/queries.md.

Needs Docker. Run from the repository root: python samples/graph/sample_queries.py
samples/graph/check_graph.py notices when a query changed after the document was written.
"""
import datetime as dt
import pathlib
import re
import secrets
import subprocess
import sys
import time

import yaml
from neo4j import GraphDatabase

from graph_lib import cypher, queries_fingerprint

NOW = dt.datetime(2026, 12, 1, 12, tzinfo=dt.timezone.utc)
policy = yaml.safe_load(pathlib.Path("configs/graph/policy.yaml").read_text(encoding="utf-8"))
caps = policy["lookup"]["public_above"]
T = policy["templates"]


def ago(**kw):
    return NOW - dt.timedelta(**kw)


def payment(n, merchant, at, device=None, address=None, ip=None, opened=2000, payer=None, payee=None, name=None):
    return {"card": f"card-{n}", "card_created_at": NOW - dt.timedelta(days=opened), "bin": "431940", "issuer": "Sample Bank", "product": "CLASSIC", "merchant": merchant, "merchant_name": name, "mcc": "5732", "at": at,
            "amount": 1500.0, "channel": "ECOMMERCE" if device else "UPI" if payer else "POS", "device": device, "os": "Android", "browser": "Chrome", "ip": ip, "ip_country": "IN", "ip_city": "Pune", "is_vpn": False, "is_proxy": False,
            "is_tor": False, "address": address, "city": "Pune", "state": "MH", "address_country": "IN", "zip": "411001", "customer": f"cust-{n}", "account": f"acct-{n}", "risk_tier": "MEDIUM", "payer": payer, "payee": payee}


def identity(n, phone, home):
    return {"customer": f"cust-{n}", "at": ago(days=60), "phones": [{"ref": phone, "carrier": "sample", "country": "IN"}], "emails": [{"ref": f"mail-{n}", "domain": "mail.example", "disposable": False}],
            "addresses": [{"ref": home, "city": "Pune", "state": "MH", "country": "IN", "zip": "411001"}]}


# People 1-2 are a family. 3 and 4 are victims whose cards a thief uses. 11-14 are invented customers. 21-33 order with one
# new device. a1-a6 pay a mule. Everybody buys at the supermarket.
identities = [identity(1, "phone-f", "home-f"), identity(2, "phone-f", "home-f"), identity(3, "phone-3", "home-3"), identity(4, "phone-4", "home-4"), *(identity(n, f"phone-r{n % 2}", "home-ring") for n in range(11, 15))]
payments = [
    payment(1, "shop-a", ago(days=3), "tablet", "home-f", "ip-f", name="Sharma Electronics"), payment(2, "shop-b", ago(days=2), "tablet", "home-f", "ip-f", name="Book World"),
    payment(3, "shop-a", ago(hours=30), "thief-phone", "drop", "ip-t"), payment(4, "shop-c", ago(hours=29), "thief-phone", "drop", "ip-t", name="Sharma Electronix"),
    *(payment(n, "super", ago(days=n % 5 + 1), opened=80 if 11 <= n <= 14 else 2000, name="City Supermarket") for n in [1, 2, 3, 4, 11, 12, 13, 14]),
    *(payment(n, "shop-c", ago(hours=n), "farm", None, "ip-farm") for n in range(21, 33)),
    *(payment(40 + i, "upi", ago(hours=3 + i), payer=f"upi-a{i}", payee="upi-mule") for i in range(1, 7)), payment(50, "upi", ago(hours=1), payer="upi-mule", payee="upi-boss"),
]
labels = [{"type": "Card", "ref": "card-3", "label": "compromised", "at": ago(hours=6)}, {"type": "Device", "ref": "thief-phone", "label": "confirmed", "at": ago(hours=6)}, {"type": "Customer", "ref": "cust-11", "label": "confirmed", "at": ago(hours=6)}]

base = {"card": None, "customer": None, "device": None, "ip": None, "address": None, "payer": None, "payee": None, "merchant": None, "caps": caps, "scan": max(caps.values()) + 1, "growth_since": ago(days=policy["lookup"]["growth"]["days"]), "day_since": ago(days=1),
        "young_since": ago(days=policy["lookup"]["young_account_days"]), "ring_customers": T["GT-02"]["customers"], "mule_payers": T["GT-03"]["payers"], "farm_cards": T["GT-04"]["cards"]}
c = policy["communities"]
graph = {"graph": "sample", "concurrency": c["concurrency"]}

# id, file, when it runs, title, input, what the result means
CASES = [
    ("GQ-01", "queries/lookup", "every decision", "Neighbourhood of a transaction", {**base, "card": "card-4", "customer": "cust-4", "device": "thief-phone", "address": "drop", "ip": "ip-t"},
     "Card 4 pays with the device of a thief. The device is marked as confirmed, so the card is 1 step from fraud. At the device and the delivery address was also the card of a victim."),
    ("GQ-02", "queries/path-to-fraud", "analyst", "Shortest path to known fraud", {"card": "card-13", "caps": caps, "scan": base["scan"]},
     "Customer 13 shares contact data with customer 11, a confirmed fraudster. Counted from the card there are 4 steps. The supermarket, where both have paid, is not a path."),
    ("GQ-03", "queries/connection-growth", "analyst", "Rapid growth of connections (account farming)", {"since": base["growth_since"], "threshold": policy["lookup"]["growth"]["more_than"], "limit": 10},
     "12 cards appeared at one device and one IP address within a week. The limit is more than 10 [PDF p.11]."),
    ("GQ-04", "queries/communities", "nightly", "Communities", {**graph, "customers": c["customers_at_least"], "young_since": base["young_since"]},
     "Two groups with 3 or more customers, after louvain.cypher (modularity MODULARITY). In the ring all accounts are new and a customer is a confirmed fraudster. The device farm has no label and old cards: growth (GQ-03) finds it, not its community."),
    ("GQ-05", "queries/centrality", "nightly", "Centrality (PageRank)", {**graph, "limit": 5}, "The device and the IP address of the farm connect the most cards. Rank 1 means most central."),
    ("GQ-06", "queries/bridges", "analyst", "Bridges between groups (betweenness)", {**graph, "sample": c["betweenness_sample"], "limit": 3}, "The money of six people passes the account upi-mule on its way to the boss. No other account both receives and sends."),
    ("GQ-07", "queries/merchant-search", "analyst", "Merchants with a similar name", {"name": "sharma~ electronics~", "limit": 5}, "The second shop writes its name almost like the first. The tilde allows small differences."),
    ("GT-01", "templates/triangulation", "every decision", "Template: triangulation", {**base, "card": "card-4", "merchant": "shop-c", "device": "thief-phone", "address": "drop"}, "One other card used the same device, another shop and the same delivery address."),
    ("GT-01", "templates/triangulation", None, "Template: triangulation, for a family", {**base, "card": "card-2", "merchant": "shop-b", "device": "tablet", "address": "home-f"}, "The family has the same shape, but lives at the address. The example of p.12 as written would match here."),
    ("GT-02", "templates/synthetic-ring", "every decision", "Template: ring of synthetic identities", {**base, "customer": "cust-12"}, "Four customers with new accounts share a home address and two phones."),
    ("GT-03", "templates/mule-account", "every decision", "Template: money mule", {**base, "payer": "upi-mule", "payee": "upi-boss"}, "Six new payers within a day, and the money goes on."),
    ("GT-04", "templates/device-farm", "every decision", "Template: device farm", {**base, "device": "farm"}, "12 cards started to use one device within a week."),
]


def show(v):
    if isinstance(v, dt.datetime) or hasattr(v, "iso_format"):
        return v.isoformat()[:16].replace("+00:00", "")
    if isinstance(v, float):
        return f"{v:.3f}".rstrip("0").rstrip(".")
    if isinstance(v, list):
        return ", ".join(map(show, v)) if len(v) <= 8 else f"{len(v)} items"
    return "" if v is None else str(v).lower() if isinstance(v, bool) else str(v)


def table(records):
    if not records:
        return ["No rows."]
    keys = [k for k in records[0].keys() if k not in ("id", "community")]
    return ["| " + " | ".join(keys) + " |", "|" + "---|" * len(keys), *("| " + " | ".join(show(r[k]) for k in keys) + " |" for r in records)]


subprocess.run(["samples/platform/neo4j/build.sh"], check=True)
password = secrets.token_hex(10)
container = subprocess.run(["docker", "run", "-d", "--rm", "-p", "127.0.0.1::7687", "-e", f"NEO4J_AUTH=neo4j/{password}", "swe2c-neo4j"], check=True, capture_output=True, text=True).stdout.strip()
try:
    while "Started." not in subprocess.run(["docker", "logs", container], capture_output=True, text=True).stdout:
        time.sleep(0.5)
    address = subprocess.run(["docker", "port", container, "7687"], check=True, capture_output=True, text=True).stdout.split()[0]
    with GraphDatabase.driver(f"bolt://{address}", auth=("neo4j", password), notifications_min_severity="OFF") as driver:
        def run(query, **parameters):
            return driver.execute_query(query, parameters).records

        for statement in cypher("schema").split(";"):
            if statement.strip():
                run(statement)
        run("CALL db.awaitIndexes(120)")
        expected = {f"{label}.{n['key']}" for label, n in yaml.safe_load(pathlib.Path("configs/graph/schema.yaml").read_text())["nodes"].items()}
        real = {f"{r['labelsOrTypes'][0]}.{r['properties'][0]}" for r in run("SHOW CONSTRAINTS YIELD labelsOrTypes, properties")}
        if not expected <= real:
            sys.exit(f"missing constraints: {expected - real}")
        run(cypher("updates/identities"), rows=identities)
        run(cypher("updates/transactions"), rows=payments)
        run(cypher("updates/labels"), rows=labels)
        run(cypher("queries/project"), graph="sample", caps=caps, scan=base["scan"])
        modularity = run(cypher("queries/louvain"), **graph)[0]["modularity"]
        out = ["# Cypher queries with results (generated)", "", "Generated by samples/graph/sample_queries.py, which ran every query on Neo4j 5.26 with a small sample graph. Do not edit by hand. Source: pp.11, 12, 34. "
               f"Fingerprint of the queries: `{queries_fingerprint()}`.", "", "The services run the same files, from [configs/graph](../../configs/graph/). Results are real output. Values that every query gets, such as limits, are in [policy.yaml](../../configs/graph/policy.yaml).", "",
               "The sample: 1 and 2 are a family. 3 and 4 are victims whose cards a thief uses. 11 to 14 are invented customers. 21 to 32 are cards at one new device. Six people pay a mule account, which passes the money on.", "",
               "| Query | Brief | Runs |", "|---|---|---|"]
        source = {"GQ-01": "Path analysis, p.11", "GQ-02": "Path analysis, p.11", "GQ-03": "Temporal analysis, p.11", "GQ-04": "Community detection, p.11", "GQ-05": "Centrality, p.11", "GQ-06": "Betweenness, p.11", "GQ-07": "Fuzzy matching, p.34"}
        out += [f"| {i} {title} | {source.get(i, 'Subgraph matching, p.12')} | {when} |" for i, _, when, title, _, _ in CASES if when] + [""]
        for i, file, when, title, parameters, meaning in CASES:
            text = cypher(file)
            used = {k: v for k, v in parameters.items() if re.search(rf"\${k}\b", text) and v is not None and k not in ("caps", "scan", "graph", "concurrency")}
            out += [f"## {i} {title}", ""]
            if when:
                out += [f"File: [{file}.cypher](../../configs/graph/{file}.cypher)", "", "```cypher", text, "```", ""]
            out += ["Input: " + ", ".join(f"{k} = {show(v)}" for k, v in used.items()), "", "Output:", "", *table(run(text, **parameters)), "", meaning.replace("MODULARITY", f"{modularity:.2f}"), ""]
        pathlib.Path("docs/08-graph/queries.md").write_text("\n".join(out), encoding="utf-8")
        print(f"wrote docs/08-graph/queries.md ({len(CASES)} results)")
finally:
    subprocess.run(["docker", "stop", "-t", "1", container], capture_output=True)
