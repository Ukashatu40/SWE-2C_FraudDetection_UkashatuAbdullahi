# RM-GEO-HEATMAP: topology

Generated from configs/events/read-models.yaml.

```mermaid
flowchart LR
  n1(["fraud.decisions<br/>risk_decision_made"]):::src
  n2(["fraud.transactions.enriched<br/>transaction_enriched"]):::src
  n3["rekey<br/>key = transaction_id (internal repartition topic)"]:::proc
  n4["rekey<br/>key = transaction_id (internal repartition topic)"]:::proc
  n5["join<br/>inner, within 5 s, grace 5 s<br/>stream-stream join of a decision with its enriched transaction"]:::proc
  n6["map<br/>geohash of precision 4 (about 39 km by 20 km) of the transaction locat"]:::proc
  n7["window<br/>tumbling 60 s, grace 10 s"]:::proc
  n8["aggregate<br/>count and sum of score per cell and action"]:::proc
  n9[("timescaledb: geo_cells_1m<br/>Geographic cells per minute: minute, up to 90 s")]:::store
  n1 --> n3
  n2 --> n4
  n3 --> n5
  n4 --> n5
  n5 --> n6
  n6 --> n7
  n7 --> n8
  n8 --> n9
  classDef src fill:#ffc58a,stroke:#b35c00,color:#000
  classDef proc fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef batch fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef store fill:#bfe3bf,stroke:#2e7d32,color:#000
```
