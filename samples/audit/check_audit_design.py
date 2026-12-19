"""Check the Audit and Compliance design (Part C4) against the brief, the event model and the protobuf schemas.

  1. the entry has exactly the 13 mandatory fields of the brief, and each exists in the protobuf schemas,
  2. every audit type is sized, retained and covered; retention meets the RBI and PCI DSS minima; object lock and tiers
     cover the retention period and the 3 months immediately available,
  3. chain: segment arithmetic, proof depth, single writer load, and the time to verify an hour and the whole chain,
  4. pseudonymisation and erasure are wired to commands, events and policies of the event model,
  5. query patterns are served by indexes, include the three queries of the brief, and every API call is audited,
  6. access control: nothing can update or delete, append is separate from read, and maintenance needs dual control that
     the event model enforces with two different roles, automatic execution and expiry.

Usage: python samples/audit/check_audit_design.py configs/events/event-model.yaml configs/audit/audit-design.yaml /tmp/api.desc
Needs: pip install pyyaml protobuf. Exit code 1 on any failure.
"""
import os
import sys
import yaml
from google.protobuf import descriptor_pb2

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from audit_lib import chain_numbers, sizing  # noqa: E402

model = yaml.safe_load(open(sys.argv[1]))
doc = yaml.safe_load(open(sys.argv[2]))
fds = descriptor_pb2.FileDescriptorSet()
fds.ParseFromString(open(sys.argv[3], "rb").read())
events = {e["name"]: e for e in model["events"]}
cmds = {c["name"]: c for c in model["commands"]}
pols = {p["id"]: p for p in model["policies"]}
roles = set(model["roles"])
errors, out = [], []

def err(m):
    errors.append(m)

msgs, enums = {}, {}
for f in fds.file:
    for m in f.message_type:
        msgs.setdefault(m.name, m)
    for e in f.enum_type:
        enums[e.name] = e
def has_field(message, field):
    m = msgs.get(message)
    return m is not None and any(x.name == field for x in m.field)

# ---- 1 entry ----
for r in doc["requirements"]:
    for sec in r["answered_by"]:
        if sec not in doc:
            err(f"requirement {r['id']} points to a missing section '{sec}'")
names = [f["name"] for f in doc["entry"]["fields"]]
if sorted(names) != sorted(doc["pdf_mandatory_fields"]) or len(names) != len(set(names)):
    err(f"entry fields differ from the mandatory list of the brief: missing {sorted(set(doc['pdf_mandatory_fields']) - set(names))}, extra {sorted(set(names) - set(doc['pdf_mandatory_fields']))}")
for f in doc["entry"]["fields"] + doc["entry"]["store_fields"] + doc["entry"]["compliance_fields"]:
    if not has_field(f["message"], f["field"]):
        known = [x.name for x in msgs[f["message"]].field] if f["message"] in msgs else "message not found"
        err(f"entry field {f.get('name', f['field'])}: {f['message']}.{f['field']} is not in the protobuf schemas (fields of {f['message']}: {known})")
if "AuditRecord" not in msgs or not any(x.name == "event" and x.type_name.endswith("AuditEvent") for x in msgs["AuditRecord"].field):
    err("AuditRecord must embed the AuditEvent in a field named event")
if "AuditEntry" in msgs:
    err("AuditEntry duplicates AuditRecord from Day 4: delete api-specs/protobuf/fraud/audit and use AuditRecord")
hr = doc["entry"]["hash_rule"]
if doc["entry"]["hash_algorithm"] != "SHA-256" or "SHA-256" not in hr or any(k not in hr for k in ("payload_digest", "previous_hash", "sequence_number", "chain_id", "recorded_at")):
    err("the hash rule must be SHA-256 over payload_digest, previous_hash, sequence_number, chain_id and recorded_at, so that no stored field can change unnoticed")
if "payload_digest" not in doc["entry"]["intake_guard"] or "Luhn" not in doc["entry"]["intake_guard"]:
    err("the intake guard must recompute payload_digest and scan for card numbers")

# ---- 2 types, retention, sizing ----
audit_types = {v.name.replace("AUDIT_EVENT_TYPE_", "") for v in enums["AuditEventType"].value} - {"UNSPECIFIED"}
sized = [s["type"] for s in doc["sizing"]["per_type"]]
if sorted(sized) != sorted(audit_types):
    err(f"sizing covers {sorted(sized)}, the schema has {sorted(audit_types)}")
used = {e["audit"] for e in events.values() if "audit" in e}
if used != audit_types:
    err(f"audit types never produced by the event model: {sorted(audit_types - used)}")
ret = doc["retention"]
need = max(ret["pdf_minimum_years"].values())
if ret["design_years"] < need:
    err(f"design retention {ret['design_years']} years is below the RBI minimum of {need}")
if doc["storage"]["object_lock"]["retention_days"] < ret["design_years"] * 365:
    err("object lock retention is shorter than the design retention")
if doc["storage"]["object_lock"]["mode"] != "compliance":
    err("object lock must be in compliance mode, governance mode can be lifted by an administrator")
tiers = doc["storage"]["tiers"]
if tiers[0]["from_day"] != 0 or any(a["to_day"] != b["from_day"] for a, b in zip(tiers, tiers[1:])):
    err("tiers must start at day 0 and be contiguous")
if tiers[0]["to_day"] < 90:
    err("the hot tier must cover the most recent 3 months [PDF p.26 via PCI DSS]")
if tiers[-1]["to_day"] < ret["design_years"] * 365 or tiers[1]["to_day"] < 365:
    err("tiers must reach one year in the warm tier and the design retention in the cold tier")
c = doc["sizing"]
z = sizing(doc)
design_gb, today_gb, entries_design, years_tb = z["design_gb"], z["today_gb"], z["entries"], z["years_tb"]
out.append(f"  entries per day: {entries_design / 1e6:.1f} M at design volume; raw {design_gb:.0f} GB/day at design, {today_gb:.0f} GB/day today")
out.append(f"  {ret['design_years']} years at design volume: {years_tb:.0f} TB raw, {years_tb / c['compression']:.0f} TB compressed (compression {c['compression']}x, ASSUMED)")
for t in tiers:
    days = t["to_day"] - t["from_day"]
    out.append(f"  tier {t['name']}: days {t['from_day']} to {t['to_day']}, {design_gb * days / 1000 / c['compression']:.1f} TB compressed at design volume")

# ---- 3 chain ----
ch = doc["chain"]
seg = ch["segment"]
n = chain_numbers(doc, z)
depth, peak_mb_s, close_s = n["depth"], n["peak_mb_s"], n["close_s"]
out.append(f"  segment closes every {close_s:.0f} s at peak (size limit) and every {seg['max_seconds']} s at the average rate; Merkle proof depth {depth} hashes")
out.append(f"  chain builder at peak: {peak_mb_s:.1f} MB/s to hash, {100 * peak_mb_s / ch['hash_mb_per_s_per_core']:.0f}% of one core")
if peak_mb_s > 0.25 * ch["hash_mb_per_s_per_core"]:
    err("a single chain builder would use more than 25% of a core at peak; shard or revisit")
hour_gb, inc_s, full_h = n["hour_gb"], n["inc_s"], n["full_h"]
out.append(f"  verification: one hour of data ({hour_gb:.1f} GB) takes {inc_s:.0f} s on one core; the whole {ret['design_years']} year chain takes {full_h:.1f} h on {ch['verify_cores']} cores (ASSUMED throughput)")
if inc_s > 600:
    err("the hourly verification would take more than 10 minutes on one core")
if full_h > 24:
    err("a full verification would take more than 24 hours")
if "compare-and-set" not in ch["single_writer"] or "lease" not in ch["single_writer"]:
    err("the single writer rule needs a lease and compare-and-set")
if "chain_id" not in ch["per_chain"] or "jurisdiction" not in ch["per_chain"]:
    err("chain.per_chain must say that chain_id equals the jurisdiction")

# ---- 4 pseudonymisation and erasure ----
ps = doc["pseudonymisation"]
if set(ps["must_be_tokenised"]) & set(ps["not_pii"]) or not ps["must_be_tokenised"] or "pan" not in ps["must_be_tokenised"]:
    err("must_be_tokenised must be non-empty, include pan, and be disjoint from not_pii")
for need_f in ("subject_refs", "jurisdiction", "payload_digest"):
    if not has_field("AuditEvent", need_f):
        err(f"AuditEvent.{need_f} is missing")
for code, j in ret["by_jurisdiction"].items():
    if j["years"] * 365 > doc["storage"]["object_lock"]["retention_days"]:
        err(f"jurisdiction {code}: {j['years']} years is longer than the object lock retention")
    if j["years"] < ret["pdf_minimum_years"]["FRAUD_DECISION"] and code == "IN":
        err("jurisdiction IN must keep entries at least as long as the RBI minimum")
if "IN" not in ret["by_jurisdiction"] or "default" not in ret["by_jurisdiction"]:
    err("retention.by_jurisdiction needs IN and default")
for n in ("PseudonymiseSubject", "AssessErasureRequest"):
    if n not in cmds:
        err(f"command {n} missing in the event model")
for n in ("erasure_request_deferred", "erasure_request_cleared", "subject_pseudonymised", "retention_period_expired", "erasure_request_received"):
    if n not in events:
        err(f"event {n} missing in the event model")
if pols.get("PO-ERASURE", {}).get("then") != "AssessErasureRequest":
    err("PO-ERASURE must assess the request, not pseudonymise at once")
if pols.get("PO-ERASURE-CLEARED", {}).get("then") != "PseudonymiseSubject" or pols.get("PO-ERASURE-CLEARED", {}).get("when") != ["erasure_request_cleared"]:
    err("PO-ERASURE-CLEARED must pseudonymise after erasure_request_cleared")
if pols.get("PO-RETENTION", {}).get("then") != "PseudonymiseSubject":
    err("PO-RETENTION must pseudonymise at expiry")

# ---- 5 queries and api ----
q = doc["queries"]
cols = set(q["index_columns"])
idx = {i["name"]: i for i in q["indexes"]}
for i in q["indexes"]:
    if not set(i["columns"]) <= cols:
        err(f"index {i['name']} uses unknown columns {sorted(set(i['columns']) - cols)}")
pat = {p["id"]: p for p in q["patterns"]}
for p in q["patterns"]:
    if p["index"] not in idx:
        err(f"{p['id']}: unknown index {p['index']}")
        continue
    if idx[p["index"]]["columns"][0] not in p["filters"]:
        err(f"{p['id']}: filters {p['filters']} do not include the leading column of {p['index']}")
    if not set(p["filters"]) <= cols:
        err(f"{p['id']}: filters {sorted(set(p['filters']) - cols)} are not indexed columns")
    if not set(p["event_types"]) <= audit_types:
        err(f"{p['id']}: unknown audit types {sorted(set(p['event_types']) - audit_types)}")
for need_t in ("FRAUD_DECISION", "RULE_CHANGE", "MODEL_DEPLOYMENT"):
    if not any(need_t in p["event_types"] for p in q["patterns"]):
        err(f"no query pattern for {need_t}, which the brief requires [PDF p.26 (c)]")
api = doc["api"]
ids = [o["id"] for o in api["operations"]]
if len(ids) != len(set(ids)):
    err("duplicate api operation ids")
for o in api["operations"]:
    if o["role"] not in roles:
        err(f"api {o['id']}: unknown role {o['role']}")
    if o["pattern"] is not None and o["pattern"] not in pat:
        err(f"api {o['id']}: unknown pattern {o['pattern']}")
for need_o in ("verifyRange", "getEntry"):
    if need_o not in ids:
        err(f"api operation {need_o} is required for independent verification [PDF p.26 (4)]")
for p in pat:
    if not any(o["pattern"] == p for o in api["operations"]):
        err(f"pattern {p} is not served by an api operation")
if "PAN" not in api["card_lookup"]:
    err("api.card_lookup must state how PAN lookups are handled")
qa = cmds.get("QueryAudit")
if not qa or qa["trigger"].get("actor") not in roles or events.get("audit_queried", {}).get("audit") != "CARDHOLDER_DATA_ACCESS":
    err("every api call must be audited by QueryAudit producing audit_queried of type CARDHOLDER_DATA_ACCESS")

# ---- 6 access ----
ac = doc["access"]
ops = {o["op"]: o for o in ac["operations"]}
for o in ac["operations"]:
    if o["control"] not in ("never", "single", "dual_control"):
        err(f"access {o['op']}: unknown control {o['control']}")
    if o["control"] == "never" and o["allowed"]:
        err(f"access {o['op']}: control never must have no allowed identity")
    if not set(o["allowed"]) <= set(ac["identities"]):
        err(f"access {o['op']}: unknown identities {sorted(set(o['allowed']) - set(ac['identities']))}")
for must in ("update_entry", "delete_entry", "delete_segment"):
    if must not in ops or ops[must]["control"] != "never":
        err(f"{must} must exist with control never [PDF p.26 (1)]")
if ops.get("append", {}).get("allowed") != ["audit-chain-builder"]:
    err("only audit-chain-builder may append")
if set(ops.get("append", {}).get("allowed", [])) & (set(ops.get("read_entries", {}).get("allowed", [])) | set(ops.get("verify", {}).get("allowed", []))):
    err("the identity that appends must not read or verify")
dc = ac["dual_control"]
cs = [dc["request_command"], dc["approve_command"], dc["execute_command"], dc["expire_command"]]
for n in cs:
    if n not in cmds:
        err(f"dual control command {n} is not in the event model")
if all(n in cmds for n in cs):
    if len({cmds[n]["aggregate"] for n in cs}) != 1:
        err("the four dual control commands must belong to one aggregate")
    if cmds[cs[0]]["trigger"].get("actor") != dc["requester_role"] or cmds[cs[1]]["trigger"].get("actor") != dc["approver_role"]:
        err("request and approve commands must be triggered by the requester and approver roles")
    if dc["requester_role"] == dc["approver_role"]:
        err("requester and approver must be different roles")
    if "actor" in cmds[cs[2]]["trigger"] or "policy" not in cmds[cs[2]]["trigger"]:
        err("execution must be triggered by a policy, never by a person")
    if "scheduler" not in cmds[cs[3]]["trigger"]:
        err("expiry must be triggered by a scheduler")
    for n in cs:
        evs = [e for e in events.values() if e["command"] == n]
        if not evs or any(e.get("audit") != "CONFIGURATION_CHANGE" for e in evs):
            err(f"{n} must produce audit events of type CONFIGURATION_CHANGE")
    pol = pols.get("PO-AUDIT-MAINT-EXECUTE")
    if not pol or pol["then"] != dc["execute_command"] or pol["when"] != ["audit_maintenance_approved"]:
        err("PO-AUDIT-MAINT-EXECUTE must run the execute command after audit_maintenance_approved")
if dc["requester_role"] not in roles or dc["approver_role"] not in roles:
    err("dual control roles must be roles of the event model")
if not dc["approval_ttl_hours"] > 0:
    err("approval_ttl_hours must be positive")
if not any("identity" in r for r in dc["rules"]):
    err("dual control rules must require different identities, not only roles")
for o in ac["operations"]:
    if o["control"] == "dual_control":
        for r in o["allowed"]:
            if r in ops.get("append", {}).get("allowed", []):
                err(f"{o['op']}: the chain builder must not hold maintenance rights")

# ---- verification ----
for j in doc["verification"]["jobs"]:
    if j["command"] not in cmds:
        err(f"verification job {j['id']}: unknown command {j['command']}")
if cmds.get("VerifyAuditChain", {}).get("trigger", {}).get("scheduler") != "hourly":
    err("VerifyAuditChain must be scheduled hourly in the event model")

print(f"audit types: {len(audit_types)}; mandatory fields: {len(names)}; query patterns: {len(pat)}; api operations: {len(ids)}; access operations: {len(ops)}")
for line in out:
    print(line)
if errors:
    print("FAILED:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("All audit design checks passed.")