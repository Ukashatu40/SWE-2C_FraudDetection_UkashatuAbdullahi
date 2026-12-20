# Encryption strategy

Sources: pp.13, 14, 35. Decisions: [ADR-018](../adr/ADR-018-card-data-boundary.md), [ADR-020](../adr/ADR-020-mesh-and-keys.md). Keys: [key-register.md](key-register.md). PCI DSS: [pci-dss-mapping.md](pci-dss-mapping.md).

## In short

1. The best protection of a card number is not to have it. It is hashed in the first service and never stored.
2. Every connection is encrypted and both sides prove who they are.
3. Every disk is encrypted with AES-256. This protects against a stolen disk, not against a stolen login.
4. Contact data is encrypted a second time in the application, because a login to the database must not be enough to read it.

## Against whom

| Attacker | Protection | What remains |
|---|---|---|
| Listens on the network | TLS 1.3 outside, mTLS inside | - |
| Controls one service | identity per service, only the calls of the matrix, own database login | everything this service may do |
| Steals a disk, snapshot or backup | AES-256 with a key in the KMS | - |
| Has a login to a database | hashes instead of card data; contact data encrypted in the application | hashes, amounts, merchants, times |
| Steals hashes and the first 8 and last 4 digits | HMAC with a secret key | with the key, about 1,000 attempts per card |
| Administers Vault | custodians can change keys, not read them; every access is logged | two people together, see [vault.md](vault.md) |
| Administers a node of the card zone | no dumps, no shell, separate node group | can read memory. Detection, not prevention |

## In transit

| Connection | Protection | Who checks whom |
|---|---|---|
| Client to gateway | TLS 1.3 [p.14] | client checks the server; the gateway checks the token. Senders of card numbers also show a certificate |
| Service to service | mTLS 1.3 by the sidecars, certificates live 24 hours | both |
| Service to PostgreSQL, TimescaleDB | TLS with `verify-full` | server certificate; login that lives 1 hour |
| Service to Neo4j, Redis | TLS | server certificate; password from Vault |
| Service to Kafka | mTLS | both; the name in the certificate decides about topics |
| Service to a partner | TLS from the application, through the exit gateway | partner certificate; the exit checks which service is calling |

Local runs of the platform use no TLS. In the cluster it comes from the mesh, so the code has no switch for it.

## At rest

| Where | Layer 1: disk | Layer 2: content |
|---|---|---|
| Databases, Kafka, Redis snapshots, Neo4j | AES-256, key in the KMS, one per cell | card: HMAC. Person: HMAC |
| customer-profile: name, phone, email, address | as above | AES-256-GCM with a data key from Vault Transit, per row |
| Audit trail | as above, object lock | tokens instead of identifiers ([ADR-009](../adr/ADR-009-audit-store-of-record-and-erasure.md)) |
| Raw topic with the IP address | as above | none. 30 days, no subscriber, readable only by name in the permissions |
| Kubernetes secrets | etcd encrypted with the KMS | no secrets of ours are there; they come from Vault |

PCI DSS does not accept disk encryption alone for card numbers (3.5.1.2). It does not have to do this job here: there is no card number on a disk.

## Card number to hash

```
name of the card = "k" + key version + "_" + base64url( HMAC-SHA-256( key, kind + 0x00 + value ) )
kind = par | pan | token
```

| Property | Why |
|---|---|
| Keyed | the first 8 and last 4 digits are known, so without a key about 1,000 attempts are enough. Required since 31 March 2025 (3.5.1.1) |
| Whole number | required by the same rule; the first and last digits alone are not unique |
| Version in the value | old and new keys can work at the same time |
| Kind in the input | a card and a token with the same digits get different hashes |
| Deterministic | it is the key of events, counters and graph |

Hash and shortened number are stored next to each other. PCI DSS allows this if the two cannot be combined to get the number back. A secret key is such a control ([FAQ 1308](https://www.pcisecuritystandards.org/faqs/1308/)). All of it depends on this key.

## Audit events

Each producer signs its audit event with the private key of its 24-hour certificate. `producer_signature` and `producer_certificate` are in the contract. audit-compliance checks them before the entry goes into the chain. This closes the gap of Day 6, that a stolen login to Kafka could add false entries. A producer that is taken over can still sign false statements.

## Algorithms

Reviewed once a year (12.3.3).

| Use | Algorithm | Not used |
|---|---|---|
| Transport | TLS 1.3 | TLS 1.1 and older, TLS 1.2 except for a partner that has nothing else |
| Data | AES-256-GCM | CBC, ECB |
| Hash of card and person | HMAC-SHA-256, 256 bit | plain SHA-256, MD5, SHA-1 |
| Signatures | ECDSA P-256, RS256 for tokens [p.14] | HS256, `none` |

Quantum computers would break ECDSA and the key exchange of TLS, not AES-256 or HMAC. The audit signatures must hold for 7 years. The daily root in a second account protects old entries without the signature.

## State

| Built and tested | Designed only |
|---|---|
| hash with versions, links between names, no card number in database, Kafka and log | Vault agent in the pod, change of a key in operation |
| mTLS, matrix, refusal of plain text in a cluster | TLS of databases and Kafka |
| Vault policies in a real Vault | encryption of contact data (customer-profile is not built) |
| | signature of audit events (audit-compliance: Days 11 to 13) |
