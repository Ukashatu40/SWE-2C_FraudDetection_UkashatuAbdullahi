# RM-MODEL-PERFORMANCE: topology

Generated from configs/events/read-models.yaml.

```mermaid
flowchart LR
  n1{{"batch daily 03:00 UTC<br/>reads ING-SCORES, ING-LABELS"}}:::batch
  n2[("timescaledb: model_performance_daily<br/>Model performance by cohort: daily, up to 27 h")]:::store
  n3{{"batch daily 04:00 UTC<br/>reads ING-SCORES, ING-LABELS"}}:::batch
  n4[("timescaledb: model_comparison<br/>Challenger versus champion: daily, up to 26 h")]:::store
  n1 --> n2
  n3 --> n4
  classDef src fill:#ffc58a,stroke:#b35c00,color:#000
  classDef proc fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef batch fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef store fill:#bfe3bf,stroke:#2e7d32,color:#000
```
