# RM-CASE-TIMELINE: topology

Generated from configs/events/read-models.yaml.

```mermaid
flowchart LR
  n1(["events of this service<br/>20 events"]):::src
  n2(["fraud.alerts<br/>fraud_alert_raised"]):::src
  n3(["fraud.notifications.status<br/>notification_sent, notification_delivered, notification_failed"]):::src
  n4[("postgres: case_timeline<br/>Case timeline: continuous, up to 5 s")]:::store
  n1 --> n4
  n2 --> n4
  n3 --> n4
  classDef src fill:#ffc58a,stroke:#b35c00,color:#000
  classDef proc fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef batch fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef store fill:#bfe3bf,stroke:#2e7d32,color:#000
```
