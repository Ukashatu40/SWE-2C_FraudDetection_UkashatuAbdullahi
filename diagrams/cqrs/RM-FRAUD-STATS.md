# RM-FRAUD-STATS: topology

Generated from configs/events/read-models.yaml.

```mermaid
flowchart LR
  n1(["fraud.decisions<br/>risk_decision_made"]):::src
  n2["rekey<br/>key = market, channel, action (logical attributes of the decision even"]:::proc
  n3["window<br/>tumbling 60 s, grace 10 s"]:::proc
  n4["aggregate<br/>count, sum of amount, sum of score, maximum score"]:::proc
  n5[("timescaledb: fraud_stats_1m<br/>Decision statistics per minute: continuous, up to 5 s")]:::store
  n1 --> n2
  n2 --> n3
  n3 --> n4
  n4 --> n5
  classDef src fill:#ffc58a,stroke:#b35c00,color:#000
  classDef proc fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef batch fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef store fill:#bfe3bf,stroke:#2e7d32,color:#000
```
