"""Runnable demonstration of the audit chain design (Part C4), using the shape of AuditEvent and AuditRecord from Day 4:
hash chain, signed Merkle segments, inclusion proofs, tamper detection, intake guard and pseudonymisation by deleting a vault
mapping. Standard library only. Not production code: HMAC stands in for the KMS signature.

Usage: python samples/audit/hash_chain_demo.py        Exit code 1 if any property does not hold.
"""
import hashlib
import hmac
import json
import os
import re
import sys

ZERO = b"\x00" * 32
SEGMENT_ENTRIES = 100          # small segments so the demo covers several of them
SIGNING_KEY = os.urandom(32)   # stand-in for the non-exportable KMS key
EPOCH_KEY = os.urandom(32)     # epoch key of the token service

def sha(*parts):
    return hashlib.sha256(b"".join(parts)).digest()

def canonical(event):
    return json.dumps(event, sort_keys=True, separators=(",", ":")).encode()

def payload_digest(event):
    return sha(canonical(event))                      # set by the producer over the event fields

def record_hash(rec):
    return sha(b"\x00", rec["payload_digest"], rec["previous_hash"], rec["sequence_number"].to_bytes(8, "big"),
               rec["chain_id"].encode(), rec["recorded_at"].encode())

def leaf(h):
    return sha(b"\x00", h)

def merkle_root(hashes):
    level = [leaf(h) for h in hashes]
    while len(level) > 1:
        if len(level) % 2:
            level.append(level[-1])
        level = [sha(b"\x01", level[i], level[i + 1]) for i in range(0, len(level), 2)]
    return level[0]

def merkle_proof(hashes, index):
    level, proof, i = [leaf(h) for h in hashes], [], index
    while len(level) > 1:
        if len(level) % 2:
            level.append(level[-1])
        proof.append((level[i ^ 1], i % 2))
        level = [sha(b"\x01", level[k], level[k + 1]) for k in range(0, len(level), 2)]
        i //= 2
    return proof

def verify_proof(h, proof, root):
    node = leaf(h)
    for sibling, is_right in proof:
        node = sha(b"\x01", sibling, node) if is_right else sha(b"\x01", node, sibling)
    return node == root

PAN = re.compile(r"\b(?:\d[ -]?){13,19}\b")
EMAIL = re.compile(r"[\w.+-]+@[\w-]+\.[\w.]+")

def luhn(number):
    digits = [int(c) for c in re.sub(r"\D", "", number)][::-1]
    return sum(d if i % 2 == 0 else (d * 2 - 9 if d * 2 > 9 else d * 2) for i, d in enumerate(digits)) % 10 == 0

class Intake(Exception):
    pass

class Chain:
    def __init__(self, chain_id="IN"):
        self.chain_id = chain_id
        self.records, self.segments, self.pending = [], [], []
        self.head = ZERO
        self.vault = {}                               # token -> identifier, owned by audit-compliance
    def token(self, identifier):
        t = hmac.new(EPOCH_KEY, identifier.encode(), "sha256").hexdigest()[:16]
        self.vault[t] = identifier
        return t
    def append(self, event, digest, recorded_at):
        if payload_digest(event) != digest:
            raise Intake("payload_digest does not match the event")
        text = json.dumps([event.get("before_state"), event.get("after_state")])
        if EMAIL.search(text) or any(luhn(m.group()) for m in PAN.finditer(text)):
            raise Intake("a state field holds a card number or an email address")
        rec = {"event": event, "payload_digest": digest, "sequence_number": len(self.records), "chain_id": self.chain_id,
               "recorded_at": recorded_at, "previous_hash": self.head}
        rec["hash"] = record_hash(rec)
        self.records.append(rec)
        self.head = rec["hash"]
        self.pending.append(rec["hash"])
        if len(self.pending) == SEGMENT_ENTRIES:
            self.close_segment()
    def close_segment(self):
        if not self.pending:
            return
        root = merkle_root(self.pending)
        previous = self.segments[-1]["root"] if self.segments else ZERO
        self.segments.append({"first": len(self.records) - len(self.pending), "count": len(self.pending), "root": root,
                              "previous_root": previous, "signature": hmac.new(SIGNING_KEY, sha(root, previous), "sha256").digest()})
        self.pending = []

def verify(records, segments):
    """Recompute everything from the records and return the first problem, or None."""
    prev = ZERO
    for i, r in enumerate(records):
        if r["sequence_number"] != i:
            return f"sequence gap or reorder at position {i}"
        if r["previous_hash"] != prev:
            return f"previous_hash broken at sequence {i}"
        if payload_digest(r["event"]) != r["payload_digest"]:
            return f"entry content changed at sequence {i}"
        if record_hash(r) != r["hash"]:
            return f"hash mismatch at sequence {i}: sequence_number, chain_id or recorded_at changed"
        prev = r["hash"]
    prev_root = ZERO
    for s in segments:
        hs = [r["hash"] for r in records[s["first"]:s["first"] + s["count"]]]
        if len(hs) != s["count"] or merkle_root(hs) != s["root"]:
            return f"segment starting at {s['first']} does not match its Merkle root"
        if s["previous_root"] != prev_root:
            return f"segment link broken at {s['first']}"
        if not hmac.compare_digest(s["signature"], hmac.new(SIGNING_KEY, sha(s["root"], s["previous_root"]), "sha256").digest()):
            return f"signature invalid on segment at {s['first']}"
        prev_root = s["root"]
    return None

def copy(chain):
    return [dict(r, event=json.loads(json.dumps(r["event"]))) for r in chain.records], [dict(s) for s in chain.segments]

results = []
def check(name, ok, detail=""):
    results.append(ok)
    print(f"  {'PASS' if ok else 'FAIL'}  {name}{(': ' + detail) if detail else ''}")

chain = Chain("IN")
for i in range(1000):
    customer = f"customer-{i % 7}"
    event = {"event_type": "FRAUD_DECISION", "jurisdiction": "IN", "actor_id": "risk-scoring", "resource_type": "transaction",
             "resource_id": f"tx-{i}", "action": "decide", "trace_id": f"t{i}", "subject_refs": [chain.token(customer), chain.token(f"device-{i % 5}")],
             "after_state": {"score": 100 + i % 700, "action": "APPROVE", "device": chain.token(f"device-{i % 5}")}}
    chain.append(event, payload_digest(event), f"2026-12-18T10:{i // 60 % 60:02d}:{i % 60:02d}Z")
chain.close_segment()
print(f"chain IN of {len(chain.records)} records in {len(chain.segments)} signed segments")

check("an untouched chain verifies", verify(chain.records, chain.segments) is None)

recs, segs = copy(chain)
recs[412]["event"]["after_state"]["score"] = 1
msg = verify(recs, segs)
check("changing the content of one entry is detected at that entry", msg == "entry content changed at sequence 412", msg or "")

recs, segs = copy(chain)
recs[250]["recorded_at"] = "2026-01-01T00:00:00Z"
msg = verify(recs, segs)
check("changing recorded_at is detected because it is in the hash", msg == "hash mismatch at sequence 250: sequence_number, chain_id or recorded_at changed", msg or "")

recs, segs = copy(chain)
recs[260]["chain_id"] = "EU"
msg = verify(recs, segs)
check("moving a record to another chain_id is detected", msg is not None and "chain_id" in msg, msg or "")

recs, segs = copy(chain)
del recs[600]
msg = verify(recs, segs)
check("deleting an entry is detected", msg is not None, msg or "")

recs, segs = copy(chain)
recs[300], recs[301] = recs[301], recs[300]
msg = verify(recs, segs)
check("reordering two entries is detected", msg is not None, msg or "")

recs, segs = copy(chain)
r = recs[700]
r["event"]["after_state"]["score"] = 2
r["payload_digest"] = payload_digest(r["event"])
r["hash"] = record_hash(r)
msg = verify(recs, segs)
check("rewriting an entry, its digest and its own hash is still detected by the next link", msg == "previous_hash broken at sequence 701", msg or "")

recs, segs = copy(chain)
for i in range(700, 1000):
    r = recs[i]
    if i == 700:
        r["event"]["after_state"]["score"] = 3
        r["payload_digest"] = payload_digest(r["event"])
    r["previous_hash"] = recs[i - 1]["hash"]
    r["hash"] = record_hash(r)
msg = verify(recs, segs)
check("rewriting the whole tail is detected by the signed segment roots", msg is not None and "Merkle root" in msg, msg or "")

recs, segs = copy(chain)
segs[3]["signature"] = b"\x00" * 32
msg = verify(recs, segs)
check("a forged segment signature is detected", msg is not None and "signature" in msg, msg or "")

hs = [r["hash"] for r in chain.records[0:100]]
proof = merkle_proof(hs, 37)
check("an inclusion proof verifies against the signed segment root", verify_proof(hs[37], proof, chain.segments[0]["root"]), f"{len(proof)} hashes")
check("the proof fails for a different entry", not verify_proof(hs[38], proof, chain.segments[0]["root"]))

bad = {"event_type": "CONFIGURATION_CHANGE", "jurisdiction": "IN", "after_state": {"note": "contact a@b.example"}}
for name, ev, dg in (("an event whose digest does not match", {"event_type": "RULE_CHANGE"}, b"\x01" * 32),
                     ("an event with an email address in a state field", bad, payload_digest(bad)),
                     ("an event with a card number in a state field", {"after_state": {"pan": "4111 1111 1111 1111"}}, payload_digest({"after_state": {"pan": "4111 1111 1111 1111"}}))):
    try:
        chain.append(ev, dg, "2026-12-18T11:00:00Z")
        check(f"intake rejects {name}", False)
    except Intake as e:
        check(f"intake rejects {name}", True, str(e))
check("rejected events did not enter the chain", len(chain.records) == 1000 and verify(chain.records, chain.segments) is None)

# pseudonymisation: delete the vault mappings of one customer; entries and hashes do not change
target = hmac.new(EPOCH_KEY, b"customer-3", "sha256").hexdigest()[:16]
check("before deletion the token resolves to the customer", chain.vault.get(target) == "customer-3")
del chain.vault[target]
check("after deletion the token resolves to nothing", target not in chain.vault)
check("after deletion the chain verifies unchanged", verify(chain.records, chain.segments) is None)
check("the token is still in the entries, so entries stay linkable until the epoch key is destroyed", any(target in r["event"]["subject_refs"] for r in chain.records))

print("ALL AUDIT CHAIN PROPERTIES HOLD" if all(results) else "SOME PROPERTIES FAILED")
sys.exit(0 if all(results) else 1)