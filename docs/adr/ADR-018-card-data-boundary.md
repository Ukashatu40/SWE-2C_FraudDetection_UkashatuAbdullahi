# ADR-018: Card numbers end in transaction-ingestion

Status: Accepted (Day 10)
Related: ADR-005, ADR-006, ADR-009, ADR-019, brief pp.13, 33, 35. Data flow: [diagram](../../diagrams/security/02-card-data-flow.md)

## Context

The brief asks for PAN tokenisation (p.35) and uses a hash of the card number as the key of events, features and graph (pp.7, 33). Three questions follow. May a client send a card number at all? How is it turned into a key that stays the same for years? Who can turn it back?

A plain hash is no protection. The first 8 and the last 4 digits are stored for display, the last one is a check digit, so about 1,000 numbers remain for a 16-digit card. Anyone with the table can try them all in a moment. The secret key is the only protection.

## Decision

1. **Network token first.** Every client may send a token. A card number needs the scope `cards:pan` and, at the gateway, a client certificate. Clients with the old API key can only send tokens.
2. **transaction-ingestion is the end of the line.** It computes HMAC-SHA-256 of the whole number in memory. Database, Kafka, logs and all other services only see the hash, the first 8 and the last 4 digits. No service can turn the hash back, and there is no table that could.
3. **One card has one name.** A payment can carry the number, one of many tokens, and the payment account reference (PAR), which is the same for all tokens of a card. Each value is hashed. If one hash was seen before, the card keeps the name it got then. Otherwise the first hash becomes the name.
4. **Keys have versions.** During a change, each value is hashed with the new and the old key for 400 days. A card that pays in this time gets a link from its new hash to its old name, so limits, graph and history go on.
5. **The key is in the memory of ingestion**, read from Vault at the start. A call to Vault for every payment would make Vault part of every payment.

## Alternatives considered

- **Tokens only.** Best for the scope of PCI DSS. But acquirers that still send card numbers could not be connected, and the brief names POS, ATM and e-commerce with existing clients. The way there stays open: remove the scope from the last client.
- **Token vault with a table number to token.** Can be turned back, so it is the most valuable target in the company. Nothing in this platform needs the number again: the issuer freezes a card with the reference of the payment and the last four digits.
- **Vault Transform.** Does format-preserving encryption and tokenisation, but only in the Enterprise edition, and it would be a call per payment.
- **Encryption instead of a hash.** Can be turned back with the key, and must be deterministic to work as an event key. More risk, no gain.
- **HMAC in Vault Transit.** The key never leaves Vault. Rejected for the dependency: 3,000 calls per second at the peak, and no decisions while Vault is sealed.

## Consequences

- A card that was seen only with token A and later only with token B, both without PAR, has two names. The service counts the cases it can see (`cards_with_two_names_total`) and does not merge them.
- A card that does not pay for more than 400 days around a key change starts a new history.
- If the card key leaks, card numbers can be recovered. The hashes then have to be replaced in all stores and the case reported. This is why the key is readable by one service, and by no person.
- The number stays in the memory of the Java process until the garbage collector reuses it. Strings cannot be erased. Memory dumps are therefore switched off in the card zone: core and heap dumps by `JDK_JAVA_OPTIONS` in the ConfigMap, attaching tools by `-XX:+DisableAttachMechanism` in every image.
- `toString()` of a Protobuf message in Java prints every field, also those marked `debug_redact`. Requests are therefore never logged. A test searches the database, Kafka and the log for the number.
- api-gateway also sees the number, so it is in the scope of PCI DSS too.
- During the parallel run, the old system gets the original request from memory. It is never read from the outbox, which has no card number.
