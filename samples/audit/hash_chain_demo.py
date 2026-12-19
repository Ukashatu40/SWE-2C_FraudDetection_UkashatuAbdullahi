"""Runnable demonstration of the audit chain design (Part C4): hash chain, signed Merkle segments, inclusion proofs,
tamper detection and pseudonymisation by key destruction. Standard library only. Not production code: HMAC stands in for the
KMS signature, and a hash-based stream stands in for authenticated encryption of the personal data.

Usage: python samples/audit/hash_chain_demo.py        Exit code 1 if any property does not hold.
"""
import hashlib
import hmac
import json
import os
import sys

ZERO = b"\x00" * 32
SEGMENT_ENTRIES = 100          # small segments so the demo covers several of them
SIGNING_KEY = os.urandom(32)   # stand-in for the non-exportable KMS key

def sha(*parts):
    return hashlib.sha256(b"".join(parts)).digest()

def canonical(entry):
    return json.dumps(entry, sort_keys=True, separators=(",", ":")).encode()

def entry_hash(entry, previous_hash):
    return sha(b"\x00", canonical(entry), previous_hash)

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

def keystream(key, n):
    out, counter = b"", 0
    while len(out) < n:
        out += hashlib.sha256(key + counter.to_bytes(8, "big")).digest()
        counter += 1
    return out[:n]

def encrypt(key, data):
    return bytes(a ^ b for a, b in zip(data, keystream(key, len(data))))

class Chain:
    def __init__(self):
        self.entries, self.segments, self.pending = [], [], []
        self.head = ZERO
        self.keys = {}
    def append(self, event, subject=None, pii=None):
        entry = dict(event, sequence=len(self.entries))
        if subject is not None:
            key = self.keys.setdefault(subject, os.urandom(32))
            entry["subject_ref"] = hmac.new(b"epoch-2026", subject.encode(), "sha256").hexdigest()[:16]
            entry["pii_ciphertext"] = encrypt(key, json.dumps(pii).encode()).hex()
        h = entry_hash(entry, self.head)
        self.entries.append({"entry": entry, "hash": h, "previous_hash": self.head})
        self.head = h
        self.pending.append(h)
        if len(self.pending) == SEGMENT_ENTRIES:
            self.close_segment()
    def close_segment(self):
        if not self.pending:
            return
        root = merkle_root(self.pending)
        previous = self.segments[-1]["root"] if self.segments else ZERO
        header = sha(root, previous)
        self.segments.append({"first": len(self.entries) - len(self.pending), "count": len(self.pending), "root": root,
                              "previous_root": previous, "signature": hmac.new(SIGNING_KEY, header, "sha256").digest()})
        self.pending = []

def verify(entries, segments):
    """Recompute everything from the entries and return the first problem, or None."""
    prev = ZERO
    for i, e in enumerate(entries):
        if e["entry"]["sequence"] != i:
            return f"sequence gap or reorder at position {i}"
        if e["previous_hash"] != prev:
            return f"previous_hash broken at sequence {i}"
        if entry_hash(e["entry"], prev) != e["hash"]:
            return f"entry content changed at sequence {i}"
        prev = e["hash"]
    prev_root = ZERO
    for s in segments:
        hs = [e["hash"] for e in entries[s["first"]:s["first"] + s["count"]]]
        if len(hs) != s["count"] or merkle_root(hs) != s["root"]:
            return f"segment starting at {s['first']} does not match its Merkle root"
        if s["previous_root"] != prev_root:
            return f"segment link broken at {s['first']}"
        if not hmac.compare_digest(s["signature"], hmac.new(SIGNING_KEY, sha(s["root"], s["previous_root"]), "sha256").digest()):
            return f"signature invalid on segment at {s['first']}"
        prev_root = s["root"]
    return None

def clone(chain):
    return json.loads(json.dumps({"e": [{"entry": e["entry"], "hash": e["hash"].hex(), "previous_hash": e["previous_hash"].hex()} for e in chain.entries]})), \
        [dict(s) for s in chain.segments]

def restore(entries_json):
    return [{"entry": e["entry"], "hash": bytes.fromhex(e["hash"]), "previous_hash": bytes.fromhex(e["previous_hash"])} for e in entries_json["e"]]

results = []
def check(name, ok, detail=""):
    results.append(ok)
    print(f"  {'PASS' if ok else 'FAIL'}  {name}{(': ' + detail) if detail else ''}")

chain = Chain()
for i in range(1000):
    chain.append({"event_type": "FRAUD_DECISION", "actor_id": "risk-scoring", "resource_id": f"tx-{i}", "action": "decide", "trace_id": f"t{i}",
                  "after_state": {"score": 100 + i % 700, "action": "APPROVE"}},
                 subject=f"customer-{i % 7}", pii={"customer_id": f"customer-{i % 7}", "device_id": f"d{i % 5}"})
chain.close_segment()
print(f"chain of {len(chain.entries)} entries in {len(chain.segments)} signed segments")

check("an untouched chain verifies", verify(chain.entries, chain.segments) is None)

ent, seg = clone(chain)
ent["e"][412]["entry"]["after_state"]["score"] = 1
msg = verify(restore(ent), seg)
check("changing one entry is detected at that entry", msg == "entry content changed at sequence 412", msg or "")

ent, seg = clone(chain)
del ent["e"][600]
msg = verify(restore(ent), seg)
check("deleting an entry is detected", msg is not None, msg or "")

ent, seg = clone(chain)
ent["e"][300], ent["e"][301] = ent["e"][301], ent["e"][300]
msg = verify(restore(ent), seg)
check("reordering two entries is detected", msg is not None, msg or "")

ent, seg = clone(chain)
e = ent["e"][700]
e["entry"]["after_state"]["score"] = 2
e["hash"] = entry_hash(e["entry"], bytes.fromhex(e["previous_hash"])).hex()
msg = verify(restore(ent), seg)
check("rewriting an entry and its own hash is still detected by the next link", msg == "previous_hash broken at sequence 701", msg or "")

ent, seg = clone(chain)
for i in range(700, 1000):
    en = ent["e"][i]
    if i == 700:
        en["entry"]["after_state"]["score"] = 3
    prev = bytes.fromhex(ent["e"][i - 1]["hash"])
    en["previous_hash"] = prev.hex()
    en["hash"] = entry_hash(en["entry"], prev).hex()
msg = verify(restore(ent), seg)
check("rewriting the whole tail is detected by the signed segment roots", msg is not None and "Merkle root" in msg, msg or "")

ent, seg = clone(chain)
seg[3]["signature"] = b"\x00" * 32
msg = verify(restore(ent), seg)
check("a forged segment signature is detected", msg is not None and "signature" in msg, msg or "")

hs = [e["hash"] for e in chain.entries[0:100]]
proof = merkle_proof(hs, 37)
check("an inclusion proof verifies against the signed segment root", verify_proof(hs[37], proof, chain.segments[0]["root"]), f"{len(proof)} hashes")
check("the proof fails for a different entry", not verify_proof(hs[38], proof, chain.segments[0]["root"]))

# pseudonymisation: destroy the data key of one subject; the chain must still verify and the identifier must be unrecoverable
subject = "customer-3"
sample = next(e for e in chain.entries if e["entry"].get("subject_ref") == hmac.new(b"epoch-2026", subject.encode(), "sha256").hexdigest()[:16])
cipher = bytes.fromhex(sample["entry"]["pii_ciphertext"])
before = json.loads(bytes(a ^ b for a, b in zip(cipher, keystream(chain.keys[subject], len(cipher)))))
del chain.keys[subject]
check("before key destruction the personal data can be read", before["customer_id"] == subject)
check("after key destruction the chain still verifies unchanged", verify(chain.entries, chain.segments) is None)
check("after key destruction no key exists for the subject", subject not in chain.keys)

print("ALL AUDIT CHAIN PROPERTIES HOLD" if all(results) else "SOME PROPERTIES FAILED")
sys.exit(0 if all(results) else 1)