# Card data flow

Where the card number is, and where it ends (PCI DSS 1.2.4). Red: the number is in memory. Nothing in the diagram writes it to a disk.

```mermaid
sequenceDiagram
  autonumber
  participant C as Client
  box rgb(255,235,238) Card number in memory
  participant G as api-gateway
  participant I as transaction-ingestion
  end
  participant DB as PostgreSQL of ingestion
  participant R as risk-scoring
  participant K as Kafka
  participant X as All other services
  participant V as Vault

  V-->>I: card key, at the start
  C->>G: token or card number, TLS 1.3
  opt card number
    G->>G: scope cards:pan and client certificate, or refuse
  end
  G->>I: request, mTLS, not logged
  I->>I: HMAC-SHA-256 of number, token and PAR
  Note over I: From here on only the hash,<br/>first 8 and last 4 digits
  I->>DB: payment and event of arrival, one transaction
  I->>R: hash and details of the payment
  R-->>I: decision
  I->>DB: decision and enriched event, one transaction
  I-->>G: decision, no card data
  G-->>C: decision
  DB->>K: outbox, both events
  K->>X: hash as the key
  Note over X: Issuer actions use the reference<br/>of the payment and the last 4 digits
```
