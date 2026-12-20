"""Check the C4 level 2 diagram against the RPC policies and the Kafka topics (ADR-003, brief p.36).

Usage: check_c4.py <c4-l2-container.md> <service-policies.yaml> <topics.yaml>
Solid arrows must be exactly the RPC callers, dashed arrows exactly the producers and consumers.
"""
import re
import sys

import yaml

text = open(sys.argv[1], encoding="utf-8").read()
rpcs = yaml.safe_load(open(sys.argv[2]))["rpcs"]
topics = yaml.safe_load(open(sys.argv[3]))["topics"]
AUDIT = "fraud.audit.events"  # drawn as one arrow from the service group

nodes = dict(re.findall(r'^\s*(\w+)\["([a-z-]+)"\]:::svc', text, re.M))
nodes["GW"] = "api-gateway"
edges = re.findall(r'^\s*(\w+) (-->|---|-\.->|-\.-|<-->)\|"([^"]+)"\| (\w+)\s*$', text, re.M)

drawn_rpc, drawn_pub, drawn_sub, errors = set(), set(), set(), []
for src, arrow, label, dst in edges:
    call = re.match(r"(\w+Service)\.(.+)", label)
    if call:
        if arrow != "-->":
            errors.append(f"{src} {arrow} {dst} ({label}): an RPC needs a solid arrow from caller to service")
        for method in call.group(2).split(", "):
            drawn_rpc.add((nodes.get(src, src), f"{call.group(1)}/{method}"))
    names = re.findall(r"fraud\.[a-z.]+", label)
    if names and "KAFKA" in (src, dst):
        if arrow != "-.->":
            errors.append(f"{src} {arrow} {dst} ({label}): a Kafka flow needs a dashed arrow")
        for name in names:
            if dst == "KAFKA" and src in nodes:
                drawn_pub.add((nodes[src], name))
            elif src == "KAFKA":
                drawn_sub.add((nodes.get(dst, dst), name))

want_rpc = {(c, r["rpc"].removeprefix("fraud.services.v1.")) for r in rpcs for c in r["callers"]}
want_pub = {(p, t["name"]) for t in topics for p in t["producers"] if t["name"] != AUDIT}
want_sub = {(c["service"], t["name"]) for t in topics for c in t["consumers"]}

for what, want, drawn in (
    ("RPC", want_rpc, drawn_rpc),
    ("publish", want_pub, drawn_pub),
    ("consume", want_sub, drawn_sub),
):
    errors += [f"missing {what} arrow: {a} {b}" for a, b in sorted(want - drawn)]
    errors += [f"{what} arrow not in the configuration: {a} {b}" for a, b in sorted(drawn - want)]
if f'SVC -.->|"every service publishes {AUDIT}"| KAFKA' not in text:
    errors.append(f"missing the {AUDIT} arrow from the service group")

if errors:
    print("FAILED:", *errors, sep="\n - ")
    sys.exit(1)
print(f"level 2 matches the configuration: {len(want_rpc)} RPC, {len(want_pub)} publish, {len(want_sub)} consume arrows")
