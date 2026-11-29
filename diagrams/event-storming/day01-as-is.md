# Event Storming, AS-IS monolith (Day 1)

Basis: lifecycle on p.27 and facts on p.18 of the brief. Events marked ASSUMED depend on open question Q1 or Q2 in monolith-analysis.md. The target-state storm (50+ events) is Day 6.

Colour key: blue command, orange event, yellow aggregate, pink external system, purple policy, red hotspot.

```mermaid
flowchart TB
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef hot fill:#ff9b9b,stroke:#b00020,color:#000

  NET["External: card network and channels"]:::ext
  APP["External: customer mobile app"]:::ext
  REG["External: regulatory reporting endpoints"]:::ext
  CBK["External: chargeback systems"]:::ext

  subgraph TX["Aggregate: Transaction"]
    C1["SubmitTransaction"]:::cmd --> E1(["transaction_received"]):::evt
    C2["EnrichTransaction"]:::cmd --> E2(["transaction_enriched"]):::evt
    C3["EvaluateRules"]:::cmd --> E3(["rule_evaluated"]):::evt
    E3 --> E4(["transaction_approved ASSUMED"]):::evt
    C5["FlagTransaction"]:::cmd --> E5(["transaction_flagged"]):::evt
  end

  subgraph MODEL["Aggregate: ScoringModel"]
    C6["RunBatchScoring cron every 15 min"]:::cmd --> E6(["ml_scored"]):::evt
    C7["RetrainModel"]:::cmd --> E7(["model_retrained"]):::evt
  end

  subgraph CASE["Aggregate: FraudCase"]
    C8["CreateCase"]:::cmd --> E8(["case_created"]):::evt
    C9["AssignAnalyst"]:::cmd --> E9(["case_assigned"]):::evt
    C10["ResolveCase"]:::cmd --> E10(["case_resolved"]):::evt
  end

  subgraph NOTE["Aggregate: Notification"]
    C11["NotifyCardholder"]:::cmd --> E11(["notification_sent"]):::evt
  end

  subgraph DEP["Aggregate: Deployment"]
    C12["ChangeRuleCode"]:::cmd --> E12(["rule_code_changed"]):::evt
    C13["DeployRelease Saturday window"]:::cmd --> E13(["release_deployed"]):::evt
  end

  C14["FileRegulatoryReport"]:::cmd --> E14(["regulatory_report_filed"]):::evt
  C15["InitiateChargeback ASSUMED"]:::cmd --> E15(["chargeback_initiated"]):::evt

  P1{"when received then enrich"}:::pol
  P2{"when enriched then evaluate rules"}:::pol
  P3{"when scored above threshold then flag"}:::pol
  P4{"when flagged then notify and open case"}:::pol
  P5{"when case resolved then report and chargeback"}:::pol
  P6{"every state change writes an audit row to the shared Oracle DB"}:::pol

  NET --> C1
  E1 --> P1 --> C2
  E2 --> P2 --> C3
  E6 --> P3 --> C5
  E5 --> P4
  P4 --> C11
  P4 --> C8
  E8 --> C9
  E9 -.-> C10
  E10 --> P5
  P5 --> C14
  P5 --> C15
  E11 --> APP
  E14 --> REG
  E15 --> CBK
  E12 --> C13

  H1["HOTSPOT: up to 15 min before scoring"]:::hot -.-> C6
  H2["HOTSPOT: 500+ switch-statement rules"]:::hot -.-> C3
  H3["HOTSPOT: single Oracle DB, 3 s analytics"]:::hot -.-> P6
  H4["HOTSPOT: no graph analysis"]:::hot -.-> E5
  H5["HOTSPOT: manual weekly deploy"]:::hot -.-> C13
  H6["HOTSPOT: model trained 6 months ago"]:::hot -.-> C7
```

## Event table

| #   | Command               | Trigger                 | Aggregate        | Event                    | Basis                        |
| --- | --------------------- | ----------------------- | ---------------- | ------------------------ | ---------------------------- |
| 1   | SubmitTransaction     | Card network or channel | Transaction      | transaction_received     | PDF p.27                     |
| 2   | EnrichTransaction     | Policy P1               | Transaction      | transaction_enriched     | PDF p.27                     |
| 3   | EvaluateRules         | Policy P2               | Transaction      | rule_evaluated           | PDF pp.18, 27                |
| 4   | EvaluateRules         | Rule matched            | Transaction      | rule_matched             | INFERRED                     |
| 5   | DecideInline          | System                  | Transaction      | transaction_approved     | ASSUMED (Q1)                 |
| 6   | RunBatchScoring       | Cron, 15 min            | ScoringModel     | batch_scoring_started    | PDF p.18                     |
| 7   | RunBatchScoring       | Batch end               | ScoringModel     | batch_scoring_completed  | PDF p.18                     |
| 8   | ScoreTransaction      | Batch                   | Transaction      | ml_scored                | PDF p.27                     |
| 9   | FlagTransaction       | Policy P3               | Transaction      | transaction_flagged      | PDF p.27 (threshold unknown) |
| 10  | MakeRiskDecision      | System                  | Transaction      | risk_decision_made       | PDF p.27                     |
| 11  | NotifyCardholder      | Policy P4               | Notification     | notification_sent        | PDF p.27                     |
| 12  | CreateCase            | Policy P4               | FraudCase        | case_created             | PDF p.27                     |
| 13  | AssignAnalyst         | Supervisor or system    | FraudCase        | case_assigned            | PDF p.27                     |
| 14  | StartInvestigation    | Analyst                 | FraudCase        | investigation_started    | INFERRED                     |
| 15  | ResolveCase           | Analyst                 | FraudCase        | case_resolved            | PDF p.27                     |
| 16  | InitiateChargeback    | Policy P5               | Chargeback       | chargeback_initiated     | ASSUMED                      |
| 17  | FileRegulatoryReport  | Policy P5               | RegulatoryReport | regulatory_report_filed  | PDF pp.18, 27                |
| 18  | WriteAuditEntry       | Policy P6               | AuditLog         | audit_entry_written      | PDF p.18                     |
| 19  | UpdateCustomerProfile | Processed transaction   | CustomerProfile  | customer_profile_updated | ASSUMED                      |
| 20  | ChangeRuleCode        | Developer               | RuleSet          | rule_code_changed        | PDF p.18                     |
| 21  | DeployRelease         | Ops, Saturday window    | Deployment       | release_deployed         | PDF p.18                     |
| 22  | RetrainModel          | Data team               | ScoringModel     | model_retrained          | PDF p.18, cadence ASSUMED    |

## Hotspots

| ID  | Hotspot                          | Evidence | Links to pain point |
| --- | -------------------------------- | -------- | ------------------- |
| H1  | Up to 15 minutes before scoring  | PDF p.19 | 1                   |
| H2  | 500+ switch-statement rules      | PDF p.18 | 2                   |
| H3  | One Oracle database for all data | PDF p.18 | 3, 9                |
| H4  | No graph analysis                | PDF p.28 | 5                   |
| H5  | Manual weekly deployment         | PDF p.18 | 7                   |
| H6  | Model trained 6 months ago       | PDF p.18 | 4                   |
