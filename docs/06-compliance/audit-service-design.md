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

Hash rule: `hash = SHA-256(0x00 || payload_digest || previous_hash || sequence_number || chain_id || recorded_at)`. The Day 4 comment on AuditRecord.hash covers only the event digest and previous_hash, which would leave sequence_number, chain_id and recorded_at editable without detection. They are added to the hash.

payload_digest is the SHA-256 of the canonical form of AuditEvent fields 2 to 13, set by the producer. The chain builder recomputes it on intake and rejects a mismatch.

The chain builder recomputes payload_digest, rejects an unknown jurisdiction, and scans before_state and after_state for card numbers (Luhn check) and email addresses. A failing event goes to the audit dead-letter topic with a P2 alert (ASSUMED).

| Field | Schema | Set by |
|---|---|---|
| event_type | AuditEvent.event_type | producer |
| timestamp | AuditEvent.timestamp | producer |
| actor_id | AuditEvent.actor_id | producer |
| actor_role | AuditEvent.actor_role | producer |
| resource_type | AuditEvent.resource_type | producer |
| resource_id | AuditEvent.resource_id | producer |
| action | AuditEvent.action | producer |
| before_state | AuditEvent.before_state | producer |
| after_state | AuditEvent.after_state | producer |
| justification | AuditEvent.justification | producer |
| trace_id | EventHeader.trace_id | producer |
| hash | AuditRecord.hash | chain_builder |
| previous_hash | AuditRecord.previous_hash | chain_builder |

Fields set by the chain builder: AuditRecord.sequence_number, AuditRecord.chain_id, AuditRecord.recorded_at, AuditRecord.late_entry.

A fraud decision entry carries the complete inputs, all rule results, ML scores, graph signals and the final decision in after_state, so the decision can be reproduced and explained years later [PDF p.26]. Identifiers in it are tokens (see pseudonymisation).

## (b) Storage architecture

- **Store of record**: Segments in WORM object storage (compliance-mode object lock): the store of record. Nothing can delete or overwrite a segment before its retention ends, including the account administrator.
- **Transport**: Kafka topic fraud.audit.events (key resource_id) with infinite retention through tiered storage (Day 4) feeds the chain builders; it is a buffer, not the record.
- **Index**: PostgreSQL index of entry metadata, rebuilt from the segments at any time. A superuser can change the index but not the record, and verification always checks the index against the segments.
- **Chains**: One chain per jurisdiction: AuditRecord.chain_id equals AuditEvent.jurisdiction. Each chain has its own writer, segments, object lock bucket and region.
- **Merkle segments**: Each segment has a Merkle tree over its entry hashes (leaf = SHA-256(0x00 || entry_hash), node = SHA-256(0x01 || left || right)), so one entry can be proven with a path of about 17 hashes. Segment headers link to the root of the previous segment. A segment is a storage object: an entry is located by chain_id and sequence_number.
- **Signing**: Each segment root is signed with ECDSA P-256 using a non-exportable key in an HSM-backed KMS. Only the chain builder identity may sign, and it cannot read or delete segments.
- **Anchoring**: The daily root is also written to a second WORM bucket in a separate account (ASSUMED), so one compromised account cannot rewrite both.
- **Genesis**: Sequence 0, previous_hash of 32 zero bytes, payload is the signed deployment manifest.
- **Single writer**: One active chain builder per chain holds a lease. The chain head is stored with compare-and-set, so a second writer fails the write instead of forking the chain.
- **Disaster recovery**: Segments of a chain are replicated only to locations inside the region of its jurisdiction when data localisation applies. OPEN: the Singapore DR site in the brief is outside India, so the IN chain needs an in-country second site; to be checked against the RBI directive.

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
| A compromised chain builder appends false entries | mTLS between producers and the audit service, producers sign their audit events (Day 10 security design) | A false entry would be chained like a true one; the chain proves order and integrity, not truth. |
| Producers omit audit events | Gap detection on sequence numbers per producer and the hourly verification job | An event never sent is not seen until a reconciliation against the source database. |
| A producer puts a raw identifier into a state field | The intake guard scans for card numbers and email addresses | Other identifiers are not caught by a pattern scan; the rule is enforced in the producers' tests. |

## (c) Query patterns for regulatory examination

| Id | Query | Audit types | Index | Target p99 | Returns |
|---|---|---|---|---:|---|
| Q1 | All decisions for a card in a date range | FRAUD_DECISION | idx_subject_time | 2000 ms | entries with inclusion proofs; the card is given as its token |
| Q2 | All rule changes by a specific author | RULE_CHANGE | idx_type_actor_time | 1000 ms | old and new rule version, author, approval chain |
| Q3 | All model deployments with their validation metrics | MODEL_DEPLOYMENT | idx_type_time | 1000 ms | old and new model, validation metrics and approver from after_state |
| Q4 | History of one resource | RULE_CHANGE, MODEL_DEPLOYMENT, THRESHOLD_CHANGE, CONFIGURATION_CHANGE | idx_resource | 1000 ms | all entries about one rule, model or setting in order |

Indexes: idx_subject_time (subject_ref, timestamp); idx_type_actor_time (event_type, actor_id, timestamp); idx_type_time (event_type, timestamp); idx_resource (resource_type, resource_id, sequence_number).

API base path /audit/v1. OIDC with the compliance-auditor role. External assessors get time-boxed federated accounts with the same role. Queries take subject_ref, the token of the card (its HMAC card hash). A lookup by PAN is a separate privileged operation that is itself audited; the API never logs a PAN. Every call produces an audit_queried event (QueryAudit, type CARDHOLDER_DATA_ACCESS).

| Operation | Method and path | Pattern | Role | Returns |
|---|---|---|---|---|
| queryDecisions | GET /decisions | Q1 | compliance-auditor |  |
| queryRuleChanges | GET /rule-changes | Q2 | compliance-auditor |  |
| queryModelDeployments | GET /model-deployments | Q3 | compliance-auditor |  |
| queryResourceHistory | GET /resources/{resourceType}/{resourceId}/history | Q4 | compliance-auditor |  |
| getEntry | GET /entries/{chainId}/{sequenceNumber} |  | compliance-auditor | AuditRecord, Merkle inclusion proof, signed segment root |
| verifyRange | POST /verify |  | compliance-auditor | verification report for a chain and time range: segments checked, hashes recomputed, signatures and anchors checked, first failure if any |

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

| Jurisdiction (chain) | Retention | Basis |
|---|---:|---|
| IN | 7 years | RBI minimum for transaction records [PDF p.26] |
| default | 7 years | ASSUMED: same as IN until each other jurisdiction has been reviewed. A jurisdiction with a shorter lawful period gets its own chain and object lock period. |

Within one chain all types share segments, so retention is per segment and the longest requirement governs. Jurisdictions with different periods are separated by chain, not by entry; per-type deletion would break the chain.

After expiry: Segments are retained and identifiers become unreadable (see pseudonymisation). A review of the storage cost at 10 years is open (ASSUMED).

- **Method**: Entries carry tokens, never identifiers. The producer replaces each personal identifier by a token before it publishes the event: an HMAC-SHA-256 of the identifier under an epoch key, from the token service. before_state and after_state hold tokens only, which is the Day 4 rule for AuditEvent.
- **Subject references**: AuditEvent.subject_refs lists the tokens of the data subjects of the event (customer, card, device, address of connection). They are what erasure and queries by card or customer use.
- **Vault**: The token vault, owned by audit-compliance and encrypted at rest, maps token to identifier. While the mapping exists a decision can be explained in full; the chain never contains the identifier.
- **Must be tokenised before publishing**: customer_id, device_id, ip_address, email, phone, billing_address, pan. Already pseudonymous: card_hash, transaction_id, rule_id, model_version.
- **At expiry**: When every entry that carries a token is past the retention of its jurisdiction, the vault mapping of the token is deleted by the PseudonymiseSubject command. Entries and hashes do not change. The epoch key is destroyed one retention period after its epoch ends, which makes the tokens impossible to recompute.
- **Erasure requests**: Assessed against the retention period (AssessErasureRequest). Inside the retention period they are deferred and completed at expiry. Only when no retention duty remains are they cleared and executed at once. Legal review of this reading of GDPR Article 17(3)(b) is required.
- **Limits**: Tokens remain linkable to each other until the epoch key is destroyed, so pseudonymised data is still personal data in the meantime. A raw identifier written into a state field defeats the design; the intake guard catches card numbers and email addresses only.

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
