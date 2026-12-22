# ADR-009: WORM segments as the audit store of record, tokens and a vault for erasure

Status: Accepted (Day 6, revised the same day to follow the Day 4 contract)
Related: ADR-005 (event format and delivery), configs/audit/audit-design.yaml, brief Part C4 [PDF p.26]

## Context

The brief requires an audit store that no application, administrator or database superuser can modify or delete, hash-chained entries, 7 year retention for transaction records (RBI), and GDPR erasure handled by pseudonymising identifiers after retention. Amazon QLDB, which the brief names, ended support on 31 July 2025. A database cannot guarantee that a superuser cannot modify it, and a hash chain inside a mutable database proves nothing if the attacker can recompute it. The Day 4 contract already defines AuditEvent (producer, with jurisdiction, subject_refs and payload_digest) and AuditRecord (stored form, with chain_id and sequence_number).

## Decision

1. The store of record is a set of signed, hash-chained segments in WORM object storage under compliance-mode object lock. PostgreSQL holds only a rebuildable query index. Kafka is a buffer with infinite retention, not the record.
2. One chain per jurisdiction (chain_id equals AuditEvent.jurisdiction), one active writer per chain with a lease and compare-and-set. hash = SHA-256(0x00 || payload_digest || previous_hash || sequence_number || chain_id || recorded_at). The Day 4 comment covered only the digest and previous_hash, which left three stored fields editable without detection.
3. On intake the chain builder recomputes payload_digest, rejects an unknown jurisdiction and scans state fields for card numbers and email addresses.
4. Each segment has a Merkle root signed by a non-exportable KMS key, and a daily root is anchored in a second account.
5. Retention follows the jurisdiction: a chain has one period, the longest requirement of its types governs, and a jurisdiction with a different lawful period gets its own chain.
6. Entries carry tokens, never identifiers. A token is an HMAC of the identifier under an epoch key, and a vault maps token to identifier. At expiry the vault mapping is deleted, entries and hashes do not change, and the epoch key is destroyed later.
7. An erasure request is assessed against the retention period. Inside it, it is deferred and completed at expiry. The first event model pseudonymised at once, which conflicted with the 7 year duty and was corrected.
8. Maintenance of the audit store needs two people of different roles (platform-sre requests, compliance-auditor approves), approval expires after 4 hours, execution is started by the approval and not by a person, and every step is an audit entry.

## Alternatives considered

- A ledger database: no longer an option for QLDB. Other ledger databases still have operators who can administer the store; the WORM record removes that.
- Kafka with infinite retention as the record: retention can be reconfigured by whoever administers the cluster. Kept only as a buffer.
- Pseudonymisation by rewriting entries: breaks every hash after the rewritten entry. Rejected.
- Encrypting identifiers inside entries under a key per subject (the first draft): adds fields to the contract and key management per subject for no gain over tokens and a vault. Rejected.
- One global chain: gives no way to hold different retention periods or keep a chain in its own region.

## Consequences

- About 51 TB compressed over 7 years at design volume (ASSUMED sizes), dominated by decision entries of about 4 KB. The [cost model](../11-infrastructure/cost-model.md) prices the archive at its full 7 years.
- The chain proves order and integrity, not truth: a compromised chain builder could append false entries. Since Day 10 the contract has a signature of the producer ([encryption](../10-security/encryption.md)); a producer that is taken over can still sign false statements. The intake guard catches card numbers and email addresses only.
- Open: the IN chain is replicated inside India only ([ADR-019](ADR-019-one-cell-per-jurisdiction.md)); legal review of the erasure reading; the PAN lookup operation; the contract for the audit API (part 3c).
