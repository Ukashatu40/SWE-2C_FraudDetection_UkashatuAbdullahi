"""Generate the Audit and Compliance design document and diagrams from configs/audit/audit-design.yaml (Part C4).

Writes docs/06-compliance/audit-service-design.md and diagrams/audit/*.md.
Usage (repository root): python samples/audit/generate_audit_docs.py   Needs: pip install pyyaml.
"""
import os
import sys
import yaml

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from audit_lib import chain_numbers, sizing  # noqa: E402

d = yaml.safe_load(open("configs/audit/audit-design.yaml"))
os.makedirs("docs/06-compliance", exist_ok=True)
os.makedirs("diagrams/audit", exist_ok=True)
z = sizing(d)
n = chain_numbers(d, z)
ch, seg, st, ac, dc = d["chain"], d["chain"]["segment"], d["storage"], d["access"], d["access"]["dual_control"]

def cell(x):
    return str(x).replace("|", "/")

def write_diagram(name, title, body):
    open(f"diagrams/audit/{name}.md", "w").write(f"# {title}\n\nGenerated from configs/audit/audit-design.yaml.\n\n```mermaid\n{body}\n```\n")

architecture = f"""flowchart LR
  P["Producing services<br/>decisions, rules, models, thresholds,<br/>data access, configuration, case actions<br/>identifiers replaced by tokens"]:::src
  K(["Kafka fraud.audit.events<br/>infinite retention, a buffer not the record"]):::src
  B["Chain builder<br/>single writer with a lease<br/>assigns sequence, hash, previous_hash"]:::proc
  KS["Token vault<br/>token to identifier mapping<br/>epoch key for tokens"]:::proc
  W[("WORM object storage<br/>segments, object lock {st['object_lock']['mode']}, {st['object_lock']['retention_days']} days<br/>THE STORE OF RECORD")]:::store
  A[("Anchor bucket<br/>separate account<br/>daily signed root")]:::store
  I[("PostgreSQL index<br/>rebuildable from segments")]:::store
  API["Audit API<br/>{d['api']['base_path']}<br/>entries, proofs, verify"]:::proc
  V["Verification jobs<br/>hourly and quarterly"]:::proc
  R(["Regulator or assessor<br/>compliance-auditor role"]):::act
  KMS["KMS or HSM<br/>signs segment roots"]:::proc
  P --> K --> B
  B -->|"signed segment every {seg['max_seconds']} s or {seg['max_entries']} entries"| W
  B --> KMS
  KMS -.->|signature| W
  B -->|"entries carry tokens only"| KS
  W --> A
  W --> I
  I --> API
  W --> API
  W --> V
  A --> V
  API --> R
  R -->|"every call is an audit entry"| P
  classDef src fill:#ffc58a,stroke:#b35c00,color:#000
  classDef proc fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef store fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000"""
write_diagram("01-architecture", "Audit service: storage architecture", architecture)

structure = f"""flowchart LR
  subgraph S1["Segment k: up to {seg['max_entries']} entries"]
    E1["entry 1<br/>hash = SHA-256 of entry and previous_hash"] --> E2["entry 2"] --> E3["entry ..."] --> E4["entry n"]
    E1 -.-> M["Merkle tree over entry hashes<br/>root, proof depth {n['depth']}"]
    E2 -.-> M
    E3 -.-> M
    E4 -.-> M
    M --> SG["signed header<br/>root, previous segment root, signature"]
  end
  PREV["Segment k minus 1<br/>signed header"] --> SG
  G["Genesis: sequence 0<br/>previous_hash of 32 zero bytes"] --> E1
  SG --> NEXT["Segment k plus 1<br/>header links to this root"]
  SG --> ANC["Daily root copied to the anchor bucket"]"""
write_diagram("02-hash-chain-structure", "Audit service: hash chain and Merkle segments", structure)

dual = f"""sequenceDiagram
  participant SRE as {dc['requester_role']}
  participant AUD as Audit service
  participant CA as {dc['approver_role']}
  participant CH as Audit chain
  SRE->>AUD: {dc['request_command']} (operation and parameters)
  AUD->>CH: audit entry, request recorded
  AUD-->>CA: approval needed, expires after {dc['approval_ttl_hours']} hours
  alt a different person approves in time
    CA->>AUD: {dc['approve_command']}
    AUD->>CH: audit entry, approval recorded
    Note over AUD: policy PO-AUDIT-MAINT-EXECUTE starts execution, no person does
    AUD->>AUD: {dc['execute_command']} (only the approved operation)
    AUD->>CH: audit entry, execution recorded
  else nobody approves in time
    AUD->>AUD: {dc['expire_command']}
    AUD->>CH: audit entry, expiry recorded
  end"""
write_diagram("03-dual-authorisation", "Audit service: dual authorisation of maintenance", dual)

L = ["# Audit and Compliance service (generated)", "",
     "Generated from configs/audit/audit-design.yaml by samples/audit/generate_audit_docs.py. Do not edit by hand. Part C4 of the brief [PDF p.26].", "",
     "## Requirements and where they are answered", "", "| Id | Requirement | Answered in |", "|---|---|---|"]
for r in d["requirements"]:
    L.append(f"| {r['id']} | {cell(r['text'])} | {', '.join(r['answered_by'])} |")
L += ["", "## (a) Audit entry schema", "",
      f"Hash rule: `{d['entry']['hash_rule']}`. {d['entry']['rule_note']}", "", d["entry"]["producer_digest"], "", d["entry"]["intake_guard"], "",
      "| Field | Schema | Set by |", "|---|---|---|"]
for f in d["entry"]["fields"]:
    L.append(f"| {f['name']} | {f['message']}.{f['field']} | {f['set_by']} |")
L += ["", "Fields set by the chain builder: " + ", ".join(f"{f['message']}.{f['field']}" for f in d["entry"]["store_fields"]) + ".", "",
      d["entry"]["decision_payload"], "",
      "## (b) Storage architecture", "",
      f"- **Store of record**: {st['record']}", f"- **Transport**: {st['transport']}", f"- **Index**: {st['index']}",
      f"- **Chains**: {ch['per_chain']}", f"- **Merkle segments**: {ch['merkle']}", f"- **Signing**: {ch['signing']}", f"- **Anchoring**: {ch['anchoring']}",
      f"- **Genesis**: {ch['genesis']}", f"- **Single writer**: {ch['single_writer']}", f"- **Disaster recovery**: {st['dr']}", "",
      "Diagrams: diagrams/audit/01-architecture.md and diagrams/audit/02-hash-chain-structure.md.", "",
      "### Capacity (ASSUMED volumes)", "",
      "| Quantity | Value |", "|---|---|",
      f"| Entries per day at design volume | {z['entries'] / 1e6:.1f} million |",
      f"| Raw size per day | {z['design_gb']:.0f} GB at design volume, {z['today_gb']:.0f} GB today |",
      f"| {d['retention']['design_years']} years at design volume | {z['years_tb']:.0f} TB raw, {z['compressed_tb']:.0f} TB compressed |",
      f"| Chain builder at peak | {n['peak_mb_s']:.1f} MB/s, {100 * n['peak_mb_s'] / ch['hash_mb_per_s_per_core']:.0f}% of one core |",
      f"| Segment closes every | {n['close_s']:.0f} s at peak, {seg['max_seconds']} s at the average rate |",
      f"| Verify one hour | {n['inc_s']:.0f} s on one core |",
      f"| Verify the whole chain | {n['full_h']:.1f} h on {ch['verify_cores']} cores |", "",
      "### Storage tiers", "", "| Tier | Days | Holds | Basis | Compressed size at design volume |", "|---|---|---|---|---:|"]
for t in st["tiers"]:
    L.append(f"| {t['name']} | {t['from_day']} to {t['to_day']} | {cell(t['holds'])} | {cell(t['basis'])} | {z['design_gb'] * (t['to_day'] - t['from_day']) / 1000 / d['sizing']['compression']:.1f} TB |")
L += ["", "### Residual risks", "", "| Risk | Mitigation | What remains |", "|---|---|---|"]
for r in st["residual_risks"]:
    L.append(f"| {cell(r['risk'])} | {cell(r['mitigation'])} | {cell(r['residual'])} |")
L += ["", "## (c) Query patterns for regulatory examination", "", "| Id | Query | Audit types | Index | Target p99 | Returns |", "|---|---|---|---|---:|---|"]
for p in d["queries"]["patterns"]:
    L.append(f"| {p['id']} | {cell(p['name'])} | {', '.join(p['event_types'])} | {p['index']} | {p['p99_ms']} ms | {cell(p['returns'])} |")
L += ["", "Indexes: " + "; ".join(f"{i['name']} ({', '.join(i['columns'])})" for i in d["queries"]["indexes"]) + ".", "",
      f"API base path {d['api']['base_path']}. {d['api']['auth']} {d['api']['card_lookup']} {d['api']['every_call_audited']}", "",
      "| Operation | Method and path | Pattern | Role | Returns |", "|---|---|---|---|---|"]
for o in d["api"]["operations"]:
    L.append(f"| {o['id']} | {o['method']} {o['path']} | {o['pattern'] or ''} | {o['role']} | {cell(o.get('returns', ''))} |")
rt = d["retention"]
L += ["", "## (d) Retention and pseudonymisation", "",
      "| Audit type | Minimum in the brief | Design retention |", "|---|---|---|"]
for s in d["sizing"]["per_type"]:
    mn = rt["pdf_minimum_years"].get(s["type"], rt["pdf_minimum_years"]["default"])
    L.append(f"| {s['type']} | {mn} years | {rt['design_years']} years |")
ps = d["pseudonymisation"]
L += ["", "| Jurisdiction (chain) | Retention | Basis |", "|---|---:|---|"]
for code, j in rt["by_jurisdiction"].items():
    L.append(f"| {code} | {j['years']} years | {cell(j['basis'])} |")
L += ["", rt["why_one_period"], "", f"After expiry: {rt['after_expiry']}", "",
      f"- **Method**: {ps['method']}", f"- **Subject references**: {ps['subject_refs']}", f"- **Vault**: {ps['vault']}",
      f"- **Must be tokenised before publishing**: {', '.join(ps['must_be_tokenised'])}. Already pseudonymous: {', '.join(ps['not_pii'])}.",
      f"- **At expiry**: {ps['at_expiry']}", f"- **Erasure requests**: {ps['erasure_requests']}", f"- **Limits**: {ps['limits']}", "",
      "## (e) Access control and dual authorisation", "",
      "| Operation | Control | Allowed identities |", "|---|---|---|"]
for o in ac["operations"]:
    L.append(f"| {o['op']} | {o['control']} | {', '.join(o['allowed']) or 'nobody'} |")
L += ["", f"Dual control: {dc['requester_role']} requests with {dc['request_command']}, a different {dc['approver_role']} approves with {dc['approve_command']} within {dc['approval_ttl_hours']} hours, and {dc['execute_command']} runs automatically. Otherwise {dc['expire_command']} closes the request.", ""]
L += [f"- {r}" for r in dc["rules"]]
L += ["", "Diagram: diagrams/audit/03-dual-authorisation.md.", "",
      "## Verification", "", "| Job | Schedule | Scope |", "|---|---|---|"]
for j in d["verification"]["jobs"]:
    L.append(f"| {j['id']} | {j['schedule']} | {j['scope_hours']} |")
open("docs/06-compliance/audit-service-design.md", "w").write("\n".join(L) + "\n")
print("wrote docs/06-compliance/audit-service-design.md and", len(os.listdir("diagrams/audit")), "diagrams in diagrams/audit/")