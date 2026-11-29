# C4 Level 1: System Context

Legend: dark blue person, blue system in scope, grey external system. Protocol and pattern per relationship are in the table. Items marked ASSUMED are not stated in the brief.

```mermaid
flowchart LR
  classDef person fill:#08427b,stroke:#052e56,color:#fff
  classDef system fill:#1168bd,stroke:#0b4884,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff

  CH["Cardholder<br/>[Person]"]:::person
  ME["Merchant<br/>[Person]"]:::person
  AN["Fraud analyst<br/>[Person]"]:::person
  RM["Rule manager and director<br/>[Person]"]:::person
  CO["Compliance officer and auditor<br/>[Person]"]:::person
  SRE["Platform engineer<br/>[Person]"]:::person

  FDP["ShieldPay Fraud Detection Platform<br/>[Software System]<br/>Real-time fraud decisions from rules, ML and graph analysis"]:::system

  NET["Card payment networks<br/>[Visa, Mastercard, RuPay]"]:::ext
  CBS["Core banking system<br/>[External system]"]:::ext
  APP["Customer mobile app<br/>[External system]"]:::ext
  TPE["Third-party enrichment services<br/>[Device fingerprint, IP geolocation, velocity data]"]:::ext
  REG["Regulatory reporting systems<br/>[RBI, FIU-IND, others]"]:::ext
  LEG["Legacy monolith<br/>[Java, migration period]"]:::ext
  CBK["Chargeback systems<br/>[ASSUMED]"]:::ext
  CMS["Issuer card management system<br/>[ASSUMED]"]:::ext
  MSG["Messaging providers<br/>[SMS, email, push, Slack, PagerDuty]"]:::ext

  NET -->|"Authorisation requests, sync"| FDP
  FDP -->|"Approve, step-up or decline decision, sync"| NET
  FDP <-->|"Balance and account status, REST, sync"| CBS
  FDP -->|"Push alerts and step-up challenges"| APP
  CH -->|"Uses"| APP
  FDP -->|"Fingerprint, geolocation, velocity lookups, HTTPS, sync with timeout and fallback"| TPE
  FDP -->|"Fraud and suspicious transaction reports, scheduled export or API"| REG
  LEG <-->|"Events and queries through anti-corruption layer"| FDP
  FDP <-->|"Chargeback initiation and outcomes, REST or file"| CBK
  FDP -->|"Freeze, unfreeze, block, reissue commands, REST, idempotent"| CMS
  FDP -->|"Alert delivery, HTTPS, async"| MSG
  MSG -->|"SMS, email, webhook"| CH
  MSG -->|"Webhook, email"| ME
  AN -->|"Investigates cases, web UI"| FDP
  RM -->|"Authors and approves rules, web UI"| FDP
  CO -->|"Queries audit trail and reports"| FDP
  SRE -->|"Operates and monitors"| FDP
```

## External systems

| System                        | Direction     | Protocol                                                             | Integration pattern                                | Basis            |
| ----------------------------- | ------------- | -------------------------------------------------------------------- | -------------------------------------------------- | ---------------- |
| Card payment networks         | in and out    | Network messages translated at the edge (commonly ISO 8583, ASSUMED) | Request-response, adapter in transaction-ingestion | [PDF p.5]        |
| Core banking system           | out (queries) | REST, ASSUMED                                                        | Request-response, anti-corruption layer            | [PDF p.5]        |
| Customer mobile app           | out           | Push; step-up challenge                                              | Async notification, sync challenge                 | [PDF p.5]        |
| Third-party enrichment        | out           | HTTPS                                                                | Request-response with circuit breaker and fallback | [PDF p.5]        |
| Regulatory reporting systems  | out           | Scheduled export or API, ASSUMED                                     | Batch                                              | [PDF p.5]        |
| Legacy monolith               | in and out    | Events and REST via adapter                                          | Strangler Fig with anti-corruption layer           | [PDF pp.4-5]     |
| Chargeback systems            | in and out    | REST or file, ASSUMED                                                | Adapter                                            | [PDF p.4]        |
| Issuer card management system | out           | REST, ASSUMED                                                        | Idempotent commands with compensation              | ASSUMED, see BD5 |
| Messaging providers           | out           | HTTPS                                                                | Async with retries                                 | [PDF p.4]        |
