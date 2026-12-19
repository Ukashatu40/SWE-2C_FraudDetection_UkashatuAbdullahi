# RM-CASE-BACKLOG: topology

Generated from configs/events/read-models.yaml.

```mermaid
flowchart LR
  n1(["fraud.cases.events<br/>case_created, case_assigned, case_escalated, case_resolved, case_reopened, case_cancelled"]):::src
  n2["table<br/>case_state keyed by case_id: status, priority, assignee, created_at (s"]:::proc
  n3["aggregate<br/>count per status and priority with an adder and a subtractor, so an up"]:::proc
  n4[("postgres: case_backlog_counts<br/>Backlog counts: continuous, up to 5 s")]:::store
  n5["punctuate<br/>every 60 s<br/>recompute age buckets (under 1 hour, 1 to 4 hours, over 4 hours) and S"]:::proc
  n6[("postgres: case_backlog_age<br/>Age buckets and SLA breaches: minute, up to 90 s")]:::store
  n1 --> n2
  n2 --> n3
  n3 --> n4
  n2 --> n5
  n5 --> n6
  classDef src fill:#ffc58a,stroke:#b35c00,color:#000
  classDef proc fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef batch fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef store fill:#bfe3bf,stroke:#2e7d32,color:#000
```
