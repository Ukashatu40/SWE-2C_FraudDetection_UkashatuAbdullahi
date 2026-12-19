# ADR-009: WORM segments as the audit store of record, erasure by key destruction

Status: Accepted (Day 6)
Related: ADR-005 (event format and delivery), configs/audit/audit-design.yaml, brief Part C4 [PDF p.26]

## Context

The brief requires an audit store that no application, administrator or database superuser can modify or delete, hash-chained entries, 7 year retention for transaction records (RBI), and GDPR erasure handled by pseudonymising identifiers after retention. Amazon QLDB, which the brief names, ended support on 31 July 2025. A database cannot guarantee that a superuser cannot modify it, and a hash chain inside a mutable database proves nothing if the attacker can recompute it.

## Decision

1. The store of record is a set of signed, hash-chained segments in WORM object storage under compliance-mode object lock. PostgreSQL holds only a rebuildable query index. Kafka is a buffer with infinite retention, not the record.
2. One chain with one active writer (lease plus compare-and-set). Each entry hash covers the canonical entry and the previous hash. Each segment has a Merkle root signed by a non-exportable KMS key, and a daily root is anchored in a second account.
3. All audit types share the chain, so retention is per segment and the longest requirement (7 years) governs every type.
4. Personal identifiers are stored as ciphertext under a data key per subject, and subject_ref is an HMAC under a yearly epoch key. The hash covers ciphertext, so destroying a key pseudonymises entries without touching the chain.
5. An erasure request is assessed against the retention period. Inside it, it is deferred and completed at expiry. The earlier event model pseudonymised at once, which conflicted with the 7 year duty and was corrected.
6. Maintenance of the audit store needs two people of different roles (platform-sre requests, compliance-auditor approves), approval expires after 4 hours, execution is started by the approval and not by a person, and every step is an audit entry.

## Alternatives considered

- A ledger database: no longer an option for QLDB. Other ledger databases still have operators who can administer the store; the WORM record removes that.
- Kafka with infinite retention as the record: retention can be reconfigured by whoever administers the cluster, and topic data can be deleted. Kept only as a buffer.
- Pseudonymisation by rewriting entries: breaks every hash after the rewritten entry. Rejected.
- A chain per partition: avoids a single writer but gives no total order for regulators. A single writer at 3% of one core at peak is enough.

## Consequences

- About 51 TB compressed over 7 years at design volume (ASSUMED sizes), dominated by decision entries of about 4 KB. The storage cost enters the Day 14 cost model.
- The chain proves order and integrity, not truth: a compromised chain builder could append false entries. Producer signatures are a Day 9 item.
- Open: the DR location must satisfy data localisation; legal review of the erasure reading; PAN lookup operation; contract for the audit API (part 3c).
