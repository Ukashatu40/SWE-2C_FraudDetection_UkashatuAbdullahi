# RM-CASE-BACKLOG: topology

Generated from configs/events/read-models.yaml.

```mermaid
flowchart LR
  n1(["fraud.cases.events<br/>case_created, case_assigned, case_escalated, case_resolved, case_reopened, case_cancelled"]):::src
  n2["table<br/>case_state keyed by case_id: status, priority, assignee, created_at (s"]:::proc
  n3["aggregate<br/>count per status, priority and assignee with an adder and a subtractor"]:::proc
  n4[("postgres: case_backlog_counts<br/>Backlog counts by priority and analyst: continuous, up to 5 s")]:::store
  n5["punctuate<br/>every 60 s<br/>recompute age buckets (under 1 hour, 1 to 4 hours, over 4 hours) and S"]:::proc
  n6[("postgres: case_backlog_age<br/>Age buckets and SLA breaches: minute, up to 90 s")]:::store
  n7["filter<br/>case_resolved events only"]:::proc
  n8["map<br/>stream-table lookup of priority and created_at in case_state by case_i"]:::proc
  n9["window<br/>tumbling 3600 s, grace 60 s"]:::proc
  n10["aggregate<br/>count and sum of resolution time per priority, so the average is sum d"]:::proc
  n11[("postgres: case_resolution_time_1h<br/>Average resolution time: continuous, up to 5 s")]:::store
  n1 --> n2
  n2 --> n3
  n3 --> n4
  n2 --> n5
  n5 --> n6
  n1 --> n7
  n7 --> n8
  n2 --> n8
  n8 --> n9
  n9 --> n10
  n10 --> n11
  classDef src fill:#ffc58a,stroke:#b35c00,color:#000
  classDef proc fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef batch fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef store fill:#bfe3bf,stroke:#2e7d32,color:#000
```
