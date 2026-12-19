# RM-RULE-EFFECTIVENESS: topology

Generated from configs/events/read-models.yaml.

```mermaid
flowchart LR
  n1(["fraud.rules.evaluations<br/>rule_evaluated"]):::src
  n2["flatmap<br/>one record per rule evaluated: rule_id, rule_version, hit"]:::proc
  n3["window<br/>tumbling 3600 s, grace 60 s"]:::proc
  n4["aggregate<br/>evaluations and hits per rule and version"]:::proc
  n5[("timescaledb: rule_stats_1h<br/>Rule hit counters: continuous, up to 5 s")]:::store
  n6{{"batch daily 02:00 UTC<br/>reads ING-RULEHITS, ING-ALERTS, ING-LABELS"}}:::batch
  n7[("timescaledb: rule_effectiveness_daily<br/>Rule precision and false positive rate by cohort: daily, up to 27 h")]:::store
  n1 --> n2
  n2 --> n3
  n3 --> n4
  n4 --> n5
  n6 --> n7
  classDef src fill:#ffc58a,stroke:#b35c00,color:#000
  classDef proc fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef batch fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef store fill:#bfe3bf,stroke:#2e7d32,color:#000
```
