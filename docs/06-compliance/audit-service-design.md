# Audit and Compliance service (generated)

Generated from configs/audit/audit-design.yaml by samples/audit/generate_audit_docs.py. Do not edit by hand. Part C4 of the brief [PDF p.26].

## Requirements and where they are answered

| Id | Requirement | Answered in |
|---|---|---|
| A1 | Write to an append-only store that cannot be modified or deleted by any application, administrator or database superuser | storage, access |
| A2 | Log every decision, rule change, model deployment, threshold change, cardholder data access and configuration change | retention, entry |
| A3 | Hash every entry and chain it to the previous one so tampering is detectable from the genesis block | chain |
| A4 | Regulatory query endpoints with hash chain validation | queries, api |
| A5 | Retention per RBI, PCI DSS and GDPR, handled by retaining the trail and pseudonymising identifiers after expiry | retention, pseudonymisation |

## (a) Audit entry schema

Hash rule: `hash = SHA-256(0x00 || canonical_entry || previous_hash)`. Canonical bytes of the entry (protobuf deterministic serialisation) without hash and previous_hash.

| Field | Schema | Set by |
|---|---|---|
| event_type | AuditEvent.event_type | producer |
| timestamp | EventHeader.occurred_at | producer |
| actor_id | AuditEvent.actor_id | producer |
| actor_role | AuditEvent.actor_role | producer |
| resource_type | AuditEvent.resource_type | producer |
| resource_id | AuditEvent.resource_id | producer |
| action | AuditEvent.action | producer |
| before_state | AuditEvent.before_state | producer |
| after_state | AuditEvent.after_state | producer |
| justification | AuditEvent.justification | producer |
| trace_id | EventHeader.trace_id | producer |
| hash | AuditEntry.hash | chain_builder |
| previous_hash | AuditEntry.previous_hash | chain_builder |

Additional fields set by the chain builder: AuditEntry.sequence, AuditEntry.segment_id, AuditEntry.subject_ref, AuditEntry.pii_ciphertext, AuditEntry.pii_key_id.

A fraud decision entry carries the complete inputs, all rule results, ML scores, graph signals and the final decision in after_state, so the decision can be reproduced and explained years later [PDF p.26].

## (b) Storage architecture

- **Store of record**: Segments in WORM object storage (compliance-mode object lock): the store of record. Nothing can delete or overwrite a segment before its retention ends, including the account administrator.
- **Transport**: Kafka topic fraud.audit.events with infinite retention through tiered storage (Day 4) feeds the chain builder; it is a buffer, not the record.
- **Index**: PostgreSQL index of entry metadata, rebuilt from the segments at any time. A superuser can change the index but not the record, and verification always checks the index against the segments.
- **Chain**: Each segment has a Merkle tree over its entry hashes (leaf = SHA-256(0x00 || entry_hash), node = SHA-256(0x01 || left || right)), so one entry can be proven with a path of about 17 hashes. Segment headers link to the root of the previous segment.
- **Signing**: Each segment root is signed with ECDSA P-256 using a non-exportable key in an HSM-backed KMS. Only the chain builder identity may sign, and it cannot read or delete segments.
- **Anchoring**: The daily root is also written to a second WORM bucket in a separate account (ASSUMED), so one compromised account cannot rewrite both.
- **Genesis**: Sequence 0, previous_hash of 32 zero bytes, payload is the signed deployment manifest.
- **Single writer**: One active chain builder holds a lease. The chain head is stored with compare-and-set, so a second writer fails the write instead of forking the chain.
- **Disaster recovery**: Segments are replicated to the disaster recovery site. OPEN: the target must satisfy data localisation for payment data; the Singapore DR site in the brief may not.

Diagrams: diagrams/audit/01-architecture.md and diagrams/audit/02-hash-chain-structure.md.

### Capacity (ASSUMED volumes)

| Quantity | Value |
|---|---|
| Entries per day at design volume | 25.4 million |
| Raw size per day | 100 GB at design volume, 11 GB today |
| 7 years at design volume | 255 TB raw, 51 TB compressed |
| Chain builder at peak | 13.7 MB/s, 3% of one core |
| Segment closes every | 29 s at peak, 60 s at the average rate |
| Verify one hour | 8 s on one core |
| Verify the whole chain | 4.4 h on 32 cores |

### Storage tiers

| Tier | Days | Holds | Basis | Compressed size at design volume |
|---|---|---|---|---:|
| hot | 0 to 90 | segments and full index | PCI DSS: the most recent 3 months immediately available | 1.8 TB |
| warm | 90 to 365 | segments and a reduced index | PCI DSS: 1 year of detailed trail | 5.5 TB |
| cold | 365 to 2555 | archive-class segments and a summary index; restore in hours | RBI: 7 years for transaction records | 43.7 TB |

### Residual risks

| Risk | Mitigation | What remains |
|---|---|---|
| Cloud account or organisation takeover | Separate anchor account, MFA and break-glass procedure, object lock in compliance mode | A takeover of both accounts can still destroy evidence; detection relies on anchors held elsewhere. |
| A compromised chain builder appends false entries | mTLS between producers and the audit service, producers sign their audit events (Day 9 security design) | A false entry would be chained like a true one; the chain proves order and integrity, not truth. |
| Producers omit audit events | Gap detection on sequence numbers per producer and the hourly verification job | An event never sent is not seen until a reconciliation against the source database. |

## (c) Query patterns for regulatory examination

| Id | Query | Audit types | Index | Target p99 | Returns |
|---|---|---|---|---:|---|
| Q1 | All decisions for a card in a date range | FRAUD_DECISION | idx_card_time | 2000 ms | entries with inclusion proofs |
| Q2 | All rule changes by a specific author | RULE_CHANGE | idx_type_actor_time | 1000 ms | old and new rule version, author, approval chain |
| Q3 | All model deployments with their validation metrics | MODEL_DEPLOYMENT | idx_type_time | 1000 ms | old and new model, validation metrics and approver from after_state |
| Q4 | History of one resource | RULE_CHANGE, MODEL_DEPLOYMENT, THRESHOLD_CHANGE, CONFIGURATION_CHANGE | idx_resource | 1000 ms | all entries about one rule, model or setting in order |

Indexes: idx_card_time (card_ref, timestamp); idx_type_actor_time (event_type, actor_id, timestamp); idx_type_time (event_type, timestamp); idx_resource (resource_type, resource_id, sequence).

API base path /audit/v1. OIDC with the compliance-auditor role. External assessors get time-boxed federated accounts with the same role. Queries take card_ref (the HMAC card hash). A lookup by PAN is a separate privileged operation that is itself audited; the API never logs a PAN. Every call produces an audit_queried event (QueryAudit, type CARDHOLDER_DATA_ACCESS).

| Operation | Method and path | Pattern | Role | Returns |
|---|---|---|---|---|
| queryDecisions | GET /decisions | Q1 | compliance-auditor |  |
| queryRuleChanges | GET /rule-changes | Q2 | compliance-auditor |  |
| queryModelDeployments | GET /model-deployments | Q3 | compliance-auditor |  |
| queryResourceHistory | GET /resources/{resourceType}/{resourceId}/history | Q4 | compliance-auditor |  |
| getEntry | GET /entries/{entryId} |  | compliance-auditor | entry, Merkle inclusion proof, signed segment root |
| verifyRange | POST /verify |  | compliance-auditor | verification report for a time range: segments checked, hashes recomputed, signatures and anchors checked, first failure if any |

## (d) Retention and pseudonymisation

| Audit type | Minimum in the brief | Design retention |
|---|---|---|
| FRAUD_DECISION | 7 years | 7 years |
| CASE_ACTION | 1 years | 7 years |
| CARDHOLDER_DATA_ACCESS | 1 years | 7 years |
| RULE_CHANGE | 1 years | 7 years |
| MODEL_DEPLOYMENT | 1 years | 7 years |
| THRESHOLD_CHANGE | 1 years | 7 years |
| CONFIGURATION_CHANGE | 1 years | 7 years |
| ADMIN_ACTION | 1 years | 7 years |

All types share one chain and are stored in the same segments, so retention is per segment and the longest requirement governs. Per-type deletion is not possible without breaking the chain.

After expiry: Segments are retained and personal identifiers become unreadable (see pseudonymisation). A review of the storage cost at 10 years is open (ASSUMED).

- **Method**: Field-level envelope encryption: personal identifiers are encrypted in pii_ciphertext with a data key per data subject, held in the key service. The entry hash covers the ciphertext, so destroying the key changes nothing in the chain.
- **Subject reference**: HMAC-SHA-256 of the customer identifier under an epoch key rotated every year. Destroying an epoch key makes the references of that epoch unlinkable.
- **Personal data in entries**: customer_id, device_id, ip_address, email, phone, billing_address. Not personal data: card_hash, transaction_id, rule_id, model_version.
- **At expiry**: The data key of each subject whose entries are all past retention is destroyed by the key service. This is the PseudonymiseSubject command.
- **Erasure requests**: Assessed against the retention period (AssessErasureRequest). Inside the retention period they are deferred and completed at expiry. Only when no retention duty remains are they cleared and executed at once. Legal review of this reading of GDPR Article 17(3)(b) is required.
- **Limits**: Pseudonymised data is still personal data if the HMAC key and the card hash remain linkable to other datasets. Full anonymisation also destroys the epoch key.

## (e) Access control and dual authorisation

| Operation | Control | Allowed identities |
|---|---|---|
| append | single | audit-chain-builder |
| read_entries | single | audit-api |
| verify | single | audit-api, platform-sre |
| update_entry | never | nobody |
| delete_entry | never | nobody |
| delete_segment | never | nobody |
| rebuild_index | dual_control | platform-sre |
| change_retention | dual_control | platform-sre |
| destroy_key_early | dual_control | key-service |
| legal_hold | dual_control | platform-sre |
| export_bulk | dual_control | platform-sre |
| change_access_policy | dual_control | platform-sre |
| schema_migration | dual_control | platform-sre |

Dual control: platform-sre requests with RequestAuditMaintenance, a different compliance-auditor approves with ApproveAuditMaintenance within 4 hours, and ExecuteAuditMaintenance runs automatically. Otherwise ExpireAuditMaintenance closes the request.

- The approver is a different person from the requester, checked on identity and not only on role.
- Approval expires after 4 hours and a request cannot be approved twice.
- Execution is started by the approval itself (policy PO-AUDIT-MAINT-EXECUTE), never by a person, and only for the approved operation and parameters.
- Request, approval, execution and expiry are themselves audit entries in the same chain.
- Break-glass access is a dual-controlled request with a shorter expiry and an immediate alert, not a bypass.

Diagram: diagrams/audit/03-dual-authorisation.md.

## Verification

| Job | Schedule | Scope |
|---|---|---|
| incremental | hourly | 1 |
| full | quarterly | all |
