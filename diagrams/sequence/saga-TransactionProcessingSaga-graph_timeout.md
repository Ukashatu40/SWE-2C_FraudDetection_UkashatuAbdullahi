# TransactionProcessingSaga: Graph analysis misses its deadline

Generated from configs/events/sagas.yaml.

```mermaid
sequenceDiagram
  participant Gateway as API gateway
  participant Ingestion as transaction-ingestion
  participant Profile as customer-profile
  participant Risk as risk-scoring
  participant Rules as rule-engine
  participant ML as anomaly-detection
  participant Graph as graph-analysis
  Gateway->>Ingestion: SubmitTransaction deadline 150 ms
  Ingestion-->>Gateway: transaction_received
  Ingestion->>Profile: GetProfile deadline 15 ms
  Profile-->>Ingestion: transaction_enriched
  Ingestion->>Risk: ComputeScore deadline 70 ms
  par
    Risk->>Rules: Evaluate deadline 30 ms
    Rules-->>Risk: rule_evaluated
  and
    Risk->>ML: Score deadline 25 ms
    ML-->>Risk: ml_scored
  and
    Risk->>Graph: AnalyseRelationships deadline 35 ms
    Note over Risk: proceed without graph signals and add a score margin
  end
  Risk-->>Ingestion: risk_decision_made degraded
  Ingestion-->>Gateway: decision returned
  Note over Ingestion,Risk: asynchronous tail by policies PO-GRAPH-UPDATE, PO-FEATURES, PO-ALERT-RAISE, PO-DECLINE-NOTICE, PO-STEPUP, PO-PROFILE-DECISION
```
