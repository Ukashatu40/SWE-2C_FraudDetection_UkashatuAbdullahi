# Legacy monolith analysis (Day 1)

Sources: brief sections B1.1 and B1.2 (pp.18-19), Day 1 lifecycle (p.27).
Labels: [PDF] stated in the brief. [ASSUMED] my assumption, to be confirmed or stated as an assumption in the submission. [INFERRED] derived from stated facts.
Arithmetic: 2,400,000 / 86,400 s = 27.8 transactions per second on average. 2,400,000 / 96 fifteen-minute windows = 25,000 transactions per window. 53 / 12 crore = 4.4x, about a 340% increase.

## 1. Snapshot

| Aspect     | Fact                                                                                                                                                                   | Why it matters                                                                                                         |
| ---------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------- |
| Volume     | 2.4M transactions/day across India, Southeast Asia, Middle East [PDF p.18]                                                                                             | About 28 TPS average. Peak factor is unknown. The Board asks about 10x load (p.19). Sizing basis to be fixed on Day 3. |
| Code       | Java, built 2012, 1.2M lines, 500+ rules hard-coded in switch statements with no external configuration [PDF p.18]                                                     | Every rule change is a code release.                                                                                   |
| Runtime    | WAR files on Tomcat 8.5, bare metal, co-located data centre in Mumbai, no service mesh or containerisation [PDF p.18]                                                  | No horizontal scaling, no isolation between modules.                                                                   |
| Data       | One Oracle 19c, 45 TB, holds transactions, profiles, cases, audit logs and reporting; 3 s analytical queries; no read replicas; no cross-region replication [PDF p.18] | Single point of failure, and analytics compete with transaction processing.                                            |
| ML         | Batch scoring every 15 minutes by cron, logistic regression trained 6 months ago [PDF p.18]                                                                            | About 25,000 transactions go unscored per window on average. The model is stale.                                       |
| Delivery   | Manual deployments, 4-hour maintenance window every Saturday night [PDF p.18]                                                                                          | Slow, risky changes and planned downtime.                                                                              |
| Monitoring | Not described in the brief for the legacy system [ASSUMED weak]                                                                                                        | Do not assert "no observability" as fact. State it as an assumption or leave it out.                                   |

## 2. Functional areas mapped to business capabilities

The brief does not describe the monolith's internal modules. This table is built from the stated data stores (p.18) and the transaction lifecycle (p.27). Context names are a preview for Day 2, not decisions.

| Functional area                        | Basis                                                                  | Business capability             | Candidate context                       |
| -------------------------------------- | ---------------------------------------------------------------------- | ------------------------------- | --------------------------------------- |
| Receive transactions from channels     | [PDF p.27]                                                             | Transaction intake              | Transaction Ingestion                   |
| Enrich with customer and device data   | [PDF p.27]                                                             | Transaction enrichment          | Transaction Ingestion, Customer Profile |
| Rule evaluation in switch statements   | [PDF p.18]                                                             | Fraud rule evaluation           | Fraud Analysis (Rule Engine)            |
| Batch ML scoring                       | [PDF p.18]                                                             | Anomaly scoring                 | Fraud Analysis (Anomaly Detection)      |
| Flag or approve                        | [PDF p.27]                                                             | Risk decisioning                | Risk Scoring                            |
| Notify customer when flagged           | [PDF p.27]                                                             | Customer alerting               | Notification                            |
| Assign, investigate, resolve cases     | [PDF p.27]                                                             | Fraud case management           | Case Management                         |
| Customer profiles in Oracle            | [PDF p.18]                                                             | Customer profiling              | Customer Profile                        |
| Audit logs in Oracle                   | [PDF p.18]                                                             | Audit and compliance            | Audit and Compliance                    |
| Reporting and regulatory reporting     | [PDF pp.18, 27]                                                        | Reporting and regulatory filing | Audit and Compliance                    |
| MCC, BIN, watchlist data used by rules | [ASSUMED] location unknown                                             | Reference data management       | Reference Data                          |
| Chargeback handling                    | [ASSUMED] brief links it to case management for the target state (p.4) | Dispute and chargeback          | Case Management                         |
| Graph or relationship analysis         | [PDF p.28] does not exist                                              | none today                      | new: Graph Analysis                     |

## 3. External integrations

Direction and protocol are not given in the brief. Protocol column is my assumption.

| System                                          | Direction  | Purpose                              | Basis                        | Protocol (assumed)                                      |
| ----------------------------------------------- | ---------- | ------------------------------------ | ---------------------------- | ------------------------------------------------------- |
| Visa, Mastercard, RuPay networks                | in and out | Authorisation requests and responses | [PDF p.27]                   | Card network messaging (commonly ISO 8583) via a switch |
| Core banking system                             | in and out | Balances and account status          | [PDF p.27; purpose from p.5] | Synchronous API                                         |
| Customer mobile app                             | out        | Alerts and step-up                   | [PDF p.27]                   | Push or in-app                                          |
| Regulatory reporting endpoints                  | out        | RBI and other fraud reports          | [PDF pp.4, 27]               | Batch file or portal                                    |
| Chargeback systems                              | in and out | Dispute outcomes                     | [PDF p.4, target state]      | Unknown                                                 |
| Device and customer data sources for enrichment | in         | Enrichment                           | [PDF p.27] source unknown    | Unknown                                                 |

## 4. Pain points, impact and measurable objective

Targets marked [PDF target] come from the brief. Others are set later and marked TBD with the day.

| #   | Pain point                        | Evidence                                                                                   | Business impact                                  | Architectural objective                                                         | Measure                                                                                                                                                                 |
| --- | --------------------------------- | ------------------------------------------------------------------------------------------ | ------------------------------------------------ | ------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 1   | Batch scoring gap                 | 15-minute window; fraudsters timed 10-20 fraudulent transactions after each run [PDF p.19] | Losses before any alert                          | Score every transaction inline                                                  | Share scored before the authorisation response = 100%; p99 decision latency within the critical-path budget [PDF target 100 ms, p.6; conflict with p.15 resolved Day 3] |
| 2   | Hard-coded rules                  | 500+ switch statements [PDF p.18]                                                          | Slow response to new patterns                    | Rules as versioned configuration with lifecycle and simulation                  | Rules defined in config = 100%; change lead time TBD Day 7                                                                                                              |
| 3   | Single Oracle database            | One DB for everything, 3 s analytics, no replicas [PDF p.18]                               | Outage stops detection; reporting slows payments | Database per service; analytics on a separate read side; replication per tier   | RPO and RTO per tier [PDF target p.17]; analytical queries off the transaction path                                                                                     |
| 4   | Stale model                       | Trained 6 months ago [PDF p.18]                                                            | Missed evolving patterns                         | Monitored models with retrain triggers and champion-challenger                  | Model age within 90 days; PSI below 0.25 [PDF target p.33]                                                                                                              |
| 5   | No relationship analysis          | Synthetic ring built 90 days of history, then hit hundreds of accounts at once [PDF p.18]  | Coordinated losses                               | Graph signals in the decision                                                   | Graph query p99 below 50 ms [PDF target p.15]; ring detection measured on synthetic scenarios, TBD Day 9                                                                |
| 6   | Third-party breach exposure       | 12M cards exposed; enumeration then high-value purchases [PDF p.18]                        | Mass CNP fraud                                   | Enumeration and velocity rules, gateway rate limits, third-party API monitoring | Time to flag an enumeration burst, TBD Day 7 and 11                                                                                                                     |
| 7   | Manual deployments                | 4-hour Saturday window [PDF p.18]                                                          | Planned downtime, slow fixes                     | Automated, zero-downtime delivery                                               | Planned downtime = 0; rollback time TBD Day 14                                                                                                                          |
| 8   | False positives                   | 0.3% to 2.1%, complaints tripled [PDF p.19]                                                | Customer friction                                | Explainable decisions, shadow testing of rule changes                           | False positive rate below 0.5% [PDF target p.15]                                                                                                                        |
| 9   | Audit in the operational database | Audit logs share the Oracle DB [PDF p.18]; immutability not stated                         | Weak regulatory evidence                         | Separate append-only audit service with hash chain                              | Chain verification passes for any date range                                                                                                                            |
| 10  | Slow detection of problems        | [ASSUMED] monitoring not described                                                         | Incidents found late                             | Metrics, logs and traces with a correlation ID                                  | P1 causes reach a person within 2 to 3 minutes (TARGET, Day 12)                                                                                                                                               |

## 5. AS-IS vs TO-BE (first cut)

| Dimension  | AS-IS [PDF p.18]          | TO-BE direction [PDF target]                                          |
| ---------- | ------------------------- | --------------------------------------------------------------------- |
| Structure  | One Java monolith         | 8-12 services, one bounded context each (p.5)                         |
| Scoring    | Batch every 15 min        | Per-transaction, inline                                               |
| Rules      | Hard-coded                | Configurable, versioned, simulated (p.9)                              |
| Signals    | Rules and one batch model | Rules, ML and graph, combined into an explainable 0-1000 score (p.12) |
| Data       | One Oracle database       | Polyglot persistence, database per service (p.29)                     |
| Deployment | Manual, 4 h weekly window | CI/CD with canary, blue-green or rolling (p.17)                       |
| Resilience | Single point of failure   | Multi-region, tiered RPO and RTO (p.17)                               |
| Audit      | Same database             | Immutable, hash-chained audit service (p.26)                          |

Details come in Phase 2 and Days 2-3.

## 6. Open questions and assumptions to state in the submission

1. Are rules evaluated inline at authorisation or only in the batch? This decides how much of the 15-minute exposure comes from rules versus ML. Working assumption: rules inline, ML batch.
2. What happens to a transaction flagged after the batch: alert only, or retroactive card block? Working assumption: alert and case, no automatic block.
3. Where do BIN, MCC and watchlist data live today? Working assumption: inside the monolith database.
4. How is the monolith monitored today? Not stated.
5. What is the peak-to-average factor? Not stated. Day 3 will set an explicit sizing assumption.
