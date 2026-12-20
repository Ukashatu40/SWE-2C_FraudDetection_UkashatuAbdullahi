"""Check the gRPC contracts, deadline policies and gateway routes against each other (Day 5).

Inputs: a descriptor set built with --include_imports, configs/grpc/service-policies.yaml,
configs/gateway/routes.yaml. Checks:
  1. every RPC in package fraud.services.v1 has a policy entry, and every entry names a real RPC,
  2. every external RPC has exactly one gateway route, with the same verb and path as its
     google.api.http annotation, and every route points at an annotated external RPC,
  3. deadline arithmetic against the latency budget (decision path total, fan-out, feature calls,
     gateway timeouts),
  4. retry rules (no retry on DEADLINE_EXCEEDED, retries only for idempotent RPCs, at most 2 attempts
     on the decision path),
  5. valid gRPC status names, scopes present on every route.

Usage:
  python -m grpc_tools.protoc -I api-specs/protobuf --include_imports --descriptor_set_out=/tmp/api.desc \
      api-specs/protobuf/fraud/*/v1/*.proto
  python samples/api-contracts/check_grpc_contracts.py /tmp/api.desc configs/grpc/service-policies.yaml configs/gateway/routes.yaml
Needs: pip install protobuf pyyaml googleapis-common-protos. Exit code 1 on any failure.
"""
import sys
import yaml
from google.api import annotations_pb2
from google.protobuf import descriptor_pb2

PKG = "fraud.services.v1"
VALID_CODES = {"OK", "CANCELLED", "UNKNOWN", "INVALID_ARGUMENT", "DEADLINE_EXCEEDED", "NOT_FOUND", "ALREADY_EXISTS",
               "PERMISSION_DENIED", "RESOURCE_EXHAUSTED", "FAILED_PRECONDITION", "ABORTED", "OUT_OF_RANGE",
               "UNIMPLEMENTED", "INTERNAL", "UNAVAILABLE", "DATA_LOSS", "UNAUTHENTICATED"}

desc_path, pol_path, routes_path = sys.argv[1:4]
fds = descriptor_pb2.FileDescriptorSet()
fds.ParseFromString(open(desc_path, "rb").read())
pol = yaml.safe_load(open(pol_path))
routes = yaml.safe_load(open(routes_path))
errors = []

# 1. RPCs from the descriptors, with their http annotation
rpcs = {}
for f in fds.file:
    if f.package != PKG:
        continue
    for s in f.service:
        for m in s.method:
            name = f"{PKG}.{s.name}/{m.name}"
            http = None
            if m.options.HasExtension(annotations_pb2.http):
                rule = m.options.Extensions[annotations_pb2.http]
                verb = rule.WhichOneof("pattern")
                http = (verb.upper(), getattr(rule, verb))
            rpcs[name] = http

entries = {e["rpc"]: e for e in pol["rpcs"]}
for n in sorted(rpcs.keys() - entries.keys()):
    errors.append(f"RPC without policy entry: {n}")
for n in sorted(entries.keys() - rpcs.keys()):
    errors.append(f"policy entry for unknown RPC: {n}")

# 2. routes against annotations
by_grpc = {}
for r in routes["routes"]:
    by_grpc.setdefault(r["grpc"], []).append(r)
external = {n for n, e in entries.items() if e["exposure"] == "external"}
for n in sorted(external):
    rs = by_grpc.get(n, [])
    if len(rs) != 1:
        errors.append(f"external RPC {n} must have exactly one route, found {len(rs)}")
        continue
    r = rs[0]
    ann = rpcs.get(n)
    if ann is None:
        errors.append(f"external RPC {n} has no google.api.http annotation")
    elif (r["method"], r["path"]) != ann:
        errors.append(f"route {r['id']} is {r['method']} {r['path']} but annotation is {ann[0]} {ann[1]}")
    if not r.get("auth", {}).get("scopes"):
        errors.append(f"route {r['id']} has no scopes")
    if r["timeout_ms"] < entries[n]["deadline_ms"] + 20:
        errors.append(f"route {r['id']} timeout {r['timeout_ms']} ms leaves under 20 ms over the RPC deadline")
for g in by_grpc:
    if g not in external:
        errors.append(f"route points at {g}, which is not an external RPC in the policies")
for n, ann in rpcs.items():
    if ann is not None and n not in by_grpc:
        errors.append(f"annotated RPC {n} has no gateway route")

# 3. budget arithmetic (needs these policies to exist)
b = pol["budget"]
REQUIRED = ["RiskScoringService/ComputeScore", "RuleEngineService/Evaluate", "AnomalyDetectionService/Score",
            "GraphAnalysisService/AnalyseRelationships", "FeatureStoreService/GetFeatures",
            "CustomerProfileService/GetProfile", "TransactionIngestionService/SubmitTransaction"]
missing = [r for r in REQUIRED if f"{PKG}.{r}" not in entries]
if missing:
    errors.append(f"budget checks skipped, policies missing for: {', '.join(missing)}")
    print("FAILED:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
d = lambda n: entries[f"{PKG}.{n}"]["deadline_ms"]
cs = d("RiskScoringService/ComputeScore")
engines = {"rule-engine": d("RuleEngineService/Evaluate"), "anomaly-detection": d("AnomalyDetectionService/Score"),
           "graph-analysis": d("GraphAnalysisService/AnalyseRelationships")}
x_worst = b["intake_p99_ms"] + b["enrichment_deadline_ms"] + cs + b["record_p99_ms"]
need_cs = b["riskscoring_pre_ms"] + b["hop_ms"] + max(engines.values()) + b["aggregation_ms"] + b["persist_deadline_ms"]
print(f"decision path worst case X = {b['intake_p99_ms']} + {b['enrichment_deadline_ms']} + {cs} + {b['record_p99_ms']} = {x_worst} ms (ceiling {b['x_ceiling_ms']})")
print(f"ComputeScore needs at least {need_cs} ms (deadline {cs})")
if x_worst > b["x_ceiling_ms"]:
    errors.append(f"decision path worst case {x_worst} ms exceeds ceiling {b['x_ceiling_ms']} ms")
if cs < need_cs:
    errors.append(f"ComputeScore deadline {cs} ms is below the {need_cs} ms its fan-out and persistence need")
feat = d("FeatureStoreService/GetFeatures")
for svc, own in b["engine_own_compute_p99_ms"].items():
    uses_features = svc != "graph-analysis"
    need = (feat if uses_features else 0) + own + b["hop_ms"]
    if engines[svc] < need:
        errors.append(f"{svc} deadline {engines[svc]} ms is below {need} ms (feature call + compute + hop)")
if d("CustomerProfileService/GetProfile") > b["enrichment_deadline_ms"]:
    errors.append("GetProfile deadline exceeds the enrichment deadline")
sub = d("TransactionIngestionService/SubmitTransaction")
if sub < x_worst + 5:
    errors.append(f"SubmitTransaction deadline {sub} ms is under the decision path worst case plus 5 ms")
sub_route = by_grpc.get(f"{PKG}.TransactionIngestionService/SubmitTransaction", [{}])[0]
if sub_route and not (sub < sub_route.get("timeout_ms", 0) <= b["gateway_upstream_timeout_ms"] < b["y_ceiling_ms"]):
    errors.append("need SubmitTransaction deadline < route timeout <= gateway upstream timeout < end-to-end ceiling")

# 4. retries and codes
for n, e in entries.items():
    r = e["retry"]
    codes = set(r["retryable_codes"])
    if r["max_attempts"] > 1:
        if not codes:
            errors.append(f"{n}: retries enabled without retryable codes")
        if "DEADLINE_EXCEEDED" in codes:
            errors.append(f"{n}: DEADLINE_EXCEEDED must not be retried")
        if not e["idempotent"]:
            errors.append(f"{n}: retries on a non-idempotent RPC")
        if e["class"] == "decision-path" and r["max_attempts"] > 2:
            errors.append(f"{n}: decision-path RPCs allow at most 2 attempts")
    bad = (set(e["errors"]) | codes) - VALID_CODES
    if bad:
        errors.append(f"{n}: unknown status codes {sorted(bad)}")
    if e["exposure"] == "external" and e["class"] != "read" and "UNAUTHENTICATED" not in e["errors"]:
        errors.append(f"{n}: external RPC must list UNAUTHENTICATED")

print(f"RPCs in descriptors: {len(rpcs)}; policies: {len(entries)}; external: {len(external)}; routes: {len(routes['routes'])}")
if errors:
    print("FAILED:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("All gRPC contract checks passed.")