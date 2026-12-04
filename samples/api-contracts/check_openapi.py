"""Check the OpenAPI document against the gateway routes, the gRPC policies and the protobuf contracts (Day 5).

  1. the document is valid OpenAPI 3.0,
  2. every gateway route has exactly one operation (same method and path), and no extra operations exist,
  3. operationId and x-grpc-method match the route; security schemes and scopes match the route,
  4. documented responses are exactly 200 plus the HTTP status of every gRPC error code of the RPC,
  5. every operation has a rate limit in requests per minute and request/response examples,
  6. schemas marked x-proto-message have exactly the JSON fields of the protobuf message
     (minus path-bound fields); schemas marked x-proto-enum have exactly the enum values
     (minus *_UNSPECIFIED); request and response bodies use the RPC's own messages,
  7. query parameters are exactly the request fields not bound to the path or body,
  8. every example validates against its schema.

Usage: pip install protobuf pyyaml jsonschema openapi-spec-validator googleapis-common-protos
  python -m grpc_tools.protoc -I api-specs/protobuf --include_imports --descriptor_set_out=/tmp/api.desc api-specs/protobuf/fraud/*/v1/*.proto
  python samples/api-contracts/check_openapi.py /tmp/api.desc api-specs/openapi/fraud-api.v1.yaml configs/gateway/routes.yaml configs/grpc/service-policies.yaml
Exit code 1 on any failure.
"""
import re
import sys
import warnings
import yaml
from google.api import annotations_pb2
from google.protobuf import descriptor_pb2
from jsonschema import Draft4Validator, RefResolver
from openapi_spec_validator import validate

warnings.filterwarnings("ignore")
desc_path, spec_path, routes_path, pol_path = sys.argv[1:5]
fds = descriptor_pb2.FileDescriptorSet()
fds.ParseFromString(open(desc_path, "rb").read())
spec = yaml.safe_load(open(spec_path))
routes = yaml.safe_load(open(routes_path))
policies = {e["rpc"]: e for e in yaml.safe_load(open(pol_path))["rpcs"]}
HTTP = routes["common"]["grpc_to_http_status"]
SCHEME = {"oauth2_client_credentials": "oauth2", "oidc_jwt": "oidc", "api_key_legacy": "apiKeyLegacy"}
errors = []

try:
    validate(spec)
except Exception as e:  # noqa: BLE001
    errors.append(f"not valid OpenAPI: {str(e)[:300]}")
if not str(spec.get("openapi", "")).startswith("3.0"):
    errors.append("openapi version must be 3.0.x")

msgs, enums, methods = {}, {}, {}
for f in fds.file:
    for m in f.message_type:
        msgs[f".{f.package}.{m.name}"] = m
    for e in f.enum_type:
        enums[f".{f.package}.{e.name}"] = e
    if f.package == "fraud.services.v1":
        for s in f.service:
            for m in s.method:
                if m.options.HasExtension(annotations_pb2.http):
                    rule = m.options.Extensions[annotations_pb2.http]
                    verb = rule.WhichOneof("pattern")
                    methods[f"{f.package}.{s.name}/{m.name}"] = dict(inp=m.input_type, out=m.output_type, verb=verb, path=getattr(rule, verb), body=rule.body, name=m.name)

ops = {}
for path, item in spec["paths"].items():
    for method, o in item.items():
        ops[(method.upper(), path)] = o
route_keys = {(r["method"], r["path"]) for r in routes["routes"]}
for k in sorted(set(ops) - route_keys):
    errors.append(f"operation {k[0]} {k[1]} has no gateway route")

resolver = RefResolver.from_schema(spec)
def example_check(where, schema, examples):
    v = Draft4Validator(schema, resolver=resolver)
    for name, ex in (examples or {}).items():
        for err in v.iter_errors(ex["value"]):
            errors.append(f"{where} example '{name}': {err.message[:160]} at {'/'.join(map(str, err.path))}")

def sref(s):
    return s["$ref"].split("/")[-1] if "$ref" in s else None

for r in routes["routes"]:
    key = (r["method"], r["path"])
    o = ops.get(key)
    if o is None:
        errors.append(f"route {r['id']}: no operation for {key[0]} {key[1]}")
        continue
    rpc = r["grpc"]
    mt = methods.get(rpc)
    if mt is None:
        errors.append(f"route {r['id']}: {rpc} not found or not annotated")
        continue
    if o.get("operationId") != mt["name"]:
        errors.append(f"{r['id']}: operationId {o.get('operationId')} should be {mt['name']}")
    if o.get("x-grpc-method") != rpc:
        errors.append(f"{r['id']}: x-grpc-method does not match the route")
    # security
    used, scopes = set(), set()
    for req in o.get("security", []):
        for scheme, sc in req.items():
            used.add(scheme)
            if scheme in ("oauth2", "oidc"):
                scopes |= set(sc)
    if used != {SCHEME[s] for s in r["auth"]["schemes"]}:
        errors.append(f"{r['id']}: security schemes {sorted(used)} differ from route {sorted(SCHEME[s] for s in r['auth']['schemes'])}")
    if scopes != set(r["auth"]["scopes"]):
        errors.append(f"{r['id']}: scopes {sorted(scopes)} differ from route {sorted(r['auth']['scopes'])}")
    if "extra_scope_when" in r["auth"]:
        want = r["auth"]["extra_scope_when"]["scope"]
        if o.get("x-extra-scope-when", {}).get("scope") != want:
            errors.append(f"{r['id']}: x-extra-scope-when must name {want}")
    # responses
    expected = {"200"} | {str(HTTP[c]) for c in policies[rpc]["errors"]}
    got = set(o["responses"].keys())
    if got != expected:
        errors.append(f"{r['id']}: responses {sorted(got)} differ from expected {sorted(expected)}")
    # rate limit
    rl = o.get("x-rate-limit", {})
    nums = [rl.get("per_client_rpm"), rl.get("per_user_rpm")]
    flat = []
    for n in nums:
        flat += list(n.values()) if isinstance(n, dict) else ([n] if n else [])
    if rl.get("unit") != "requests per minute" or not flat or not all(isinstance(x, int) and x > 0 for x in flat):
        errors.append(f"{r['id']}: x-rate-limit needs unit 'requests per minute' and positive integer limits")
    # path and query parameters vs proto
    inp = msgs[mt["inp"]]
    path_fields = set(re.findall(r"\{(\w+)\}", mt["path"]))
    json_of = {f.name: f.json_name for f in inp.field}
    params = o.get("parameters", [])
    got_path = {p["name"] for p in params if p["in"] == "path"}
    if got_path != path_fields:
        errors.append(f"{r['id']}: path parameters {sorted(got_path)} differ from {sorted(path_fields)}")
    got_q = {p["name"] for p in params if p["in"] == "query"}
    if mt["body"] == "":
        want_q = {json_of[f.name] for f in inp.field if f.name not in path_fields}
        if got_q != want_q:
            errors.append(f"{r['id']}: query parameters {sorted(got_q)} differ from request fields {sorted(want_q)}")
        route_q = set(r.get("transform", {}).get("query_params", {}).keys())
        if route_q != {f.name for f in inp.field if f.name not in path_fields}:
            errors.append(f"{r['id']}: route query_params differ from request fields")
    elif got_q:
        errors.append(f"{r['id']}: operations with a body must not declare query parameters")
    # request body
    rb = o.get("requestBody")
    if mt["body"] == "*":
        if not rb:
            errors.append(f"{r['id']}: missing requestBody")
        else:
            c = rb["content"]["application/json"]
            sname = sref(c["schema"])
            sch = spec["components"]["schemas"].get(sname, {})
            if sch.get("x-proto-message") != mt["inp"].lstrip("."):
                errors.append(f"{r['id']}: request schema must be x-proto-message {mt['inp']}")
            if not c.get("examples"):
                errors.append(f"{r['id']}: request has no examples")
            example_check(f"{r['id']} request", c["schema"], c.get("examples"))
    elif rb:
        errors.append(f"{r['id']}: requestBody present but the route has no body")
    # response body
    c = o["responses"]["200"]["content"]["application/json"]
    if spec["components"]["schemas"].get(sref(c["schema"]), {}).get("x-proto-message") != mt["out"].lstrip("."):
        errors.append(f"{r['id']}: 200 schema must be x-proto-message {mt['out']}")
    if not c.get("examples"):
        errors.append(f"{r['id']}: 200 response has no examples")
    example_check(f"{r['id']} 200", c["schema"], c.get("examples"))
    for code in (expected - {"200"}) & got:
        ref = o["responses"][code]
        comp = spec["components"]["responses"].get(sref(ref), {})
        cc = comp.get("content", {}).get("application/json", {})
        if not cc.get("examples"):
            errors.append(f"{r['id']}: error response {code} has no example")
        else:
            example_check(f"{r['id']} {code}", cc["schema"], cc["examples"])

# proto-mapped schemas
checked = 0
for name, sch in spec["components"]["schemas"].items():
    if "x-proto-message" in sch:
        m = msgs.get("." + sch["x-proto-message"])
        if m is None:
            errors.append(f"schema {name}: unknown message {sch['x-proto-message']}")
            continue
        want = {f.json_name for f in m.field} - set(sch.get("x-proto-exclude", []))
        got = set(sch.get("properties", {}).keys())
        if got != want:
            errors.append(f"schema {name}: properties differ from proto (missing {sorted(want - got)}, extra {sorted(got - want)})")
        for req in sch.get("required", []):
            if req not in got:
                errors.append(f"schema {name}: required field {req} is not a property")
        checked += 1
    if "x-proto-enum" in sch:
        e = enums.get("." + sch["x-proto-enum"])
        want = {v.name for v in e.value if not v.name.endswith("_UNSPECIFIED")}
        if set(sch["enum"]) != want:
            errors.append(f"enum {name}: values differ from proto (missing {sorted(want - set(sch['enum']))}, extra {sorted(set(sch['enum']) - want)})")
        checked += 1

print(f"operations: {len(ops)}; routes: {len(routes['routes'])}; proto-mapped schemas and enums checked: {checked}; schemas: {len(spec['components']['schemas'])}")
if errors:
    print("FAILED:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("All OpenAPI checks passed.")