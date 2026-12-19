# Audit service: storage architecture

Generated from configs/audit/audit-design.yaml.

```mermaid
flowchart LR
  P["Producing services<br/>decisions, rules, models, thresholds,<br/>data access, configuration, case actions<br/>identifiers replaced by tokens"]:::src
  K(["Kafka fraud.audit.events<br/>infinite retention, a buffer not the record"]):::src
  B["Chain builder<br/>single writer with a lease<br/>assigns sequence, hash, previous_hash"]:::proc
  KS["Token vault<br/>token to identifier mapping<br/>epoch key for tokens"]:::proc
  W[("WORM object storage<br/>segments, object lock compliance, 2555 days<br/>THE STORE OF RECORD")]:::store
  A[("Anchor bucket<br/>separate account<br/>daily signed root")]:::store
  I[("PostgreSQL index<br/>rebuildable from segments")]:::store
  API["Audit API<br/>/audit/v1<br/>entries, proofs, verify"]:::proc
  V["Verification jobs<br/>hourly and quarterly"]:::proc
  R(["Regulator or assessor<br/>compliance-auditor role"]):::act
  KMS["KMS or HSM<br/>signs segment roots"]:::proc
  P --> K --> B
  B -->|"signed segment every 60 s or 100000 entries"| W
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
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
```
