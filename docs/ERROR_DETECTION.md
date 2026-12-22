# ERROR_DETECTION

Brief p.36, Day 15: "Check for the 5 embedded errors in this project document and document findings in /docs/ERROR_DETECTION.md."

Status: final (Day 15, 2026-12-22). The brief does not say which five errors it contains, so the five below are my judgement of the strongest. Each one is either a contradiction inside the brief or a statement that a primary source disproves. Twelve further findings follow, with the same kind of evidence, so that none is lost if the intended five differ. The working notes are in the [inconsistency log](02-requirements/PDF_INCONSISTENCY_LOG.md).

## Method

1. Read all 43 pages and recorded contradictions, impossible designs, dangling references and outdated facts (Days 1 to 14, as each part was designed).
2. Internal contradictions: quote both places with page numbers. External facts: one primary source (a regulator, the standard itself, the vendor), read on the date given.
3. Confidence: **High** when the text contradicts itself or the primary source says the opposite; **Medium** when the statement can be read in a way that is correct.
4. Every finding says how this design deals with it, with a link, so the correction is not only on paper.

## The five findings

| # | Page | Error | Kind | Confidence |
|---|---|---|---|---|
| 1 | p.24 | The Cosmos velocity counter is "partitioned by country", which hides a card's other countries from it | Internal: design defeats its own goal and p.6-7 | High |
| 2 | pp.15, 17, 33 | Detection rate used as an hourly or weekly signal, although fraud labels arrive 30 to 90 days later | Internal: three places against p.33 | High |
| 3 | p.26 | Amazon QLDB offered as the append-only audit store | External: end of support 31 July 2025 | High |
| 4 | p.13 | "PCI DSS mandates ... network segmentation" | External: the standard says it is not a requirement | High |
| 5 | p.17 vs p.6 | Tier 1 leaves out Anomaly Detection, which p.6 puts inside the 100 ms critical path | Internal | High |

### 1. A per-card velocity counter partitioned by country (p.24)

**Brief.** Lesson (2): "The system must maintain per-card windowed counters partitioned by country". Scenario (a): "the Kafka consumer that maintains a time-windowed count of ATM transactions per card, partitioned by country, and triggers a P1 alert when transactions from more than 2 countries occur within a 60-minute window."

**Why it is wrong.** The rule must see every country one card used within 60 minutes. If the stream is partitioned by country, one card's withdrawals in India, Hong Kong and Canada go to three partitions, each read by a different consumer. No consumer ever counts more than one country, and the alert can never fire: the exact attack of the case study passes. It also contradicts pp.6-7, which partition transactions by `card_number_hash` "to ensure all transactions for a given card" stay in order in one partition.

**Correction.** Key the stream by `card_number_hash`. Keep, per card, the set of countries seen in the last 60 minutes, and alert when it holds more than 2. Country is an attribute of the event, not the partition key. A per-country count is still useful as a separate aggregate (the heat map of p.31).

**In this design.** [Cosmos case](14-case-studies/cosmos.md#a-geographic-velocity-service), section "Partitioning"; the topic is keyed by card, and `samples/cases/cosmos_demo.py` checks that three countries in 60 minutes raise the alert.

### 2. Detection rate as a fast signal, with labels 30 to 90 days late (pp.15, 17, 33)

**Brief.** p.33: "predictions against confirmed fraud labels (available with a 30–90 day lag ...)". Against that:
- p.15: a P1 page when the "fraud detection rate drops below 80%", and the same page measures that rate by "monthly reconciliation against confirmed fraud cases";
- p.17: "even a 5% canary serving 5% of traffic generates statistically significant fraud detection metrics within a few hours";
- p.33: retrain "when weekly detection rate drops below 90%".

**Why it is wrong.** The detection rate is confirmed fraud caught divided by all confirmed fraud. Within hours of a canary, or within the week of a retraining check, almost no fraud is confirmed yet, so the rate cannot be measured, let alone with statistical significance. A P1 page on a figure known a month late wakes somebody for an old problem, and stays silent on the case that matters (a broken release today).

**Correction.** Separate leading signals from the lagging truth. Leading: a replay of known attacks through the live path, score distribution and PSI, decline and review rates, analyst decisions within days. Lagging: the confirmed detection rate, reported monthly and used to calibrate, never to page.

**In this design.** [ADR-024](adr/ADR-024-detection-rate-alert.md): a probe replays six known attacks every 5 minutes and pages within 5 to 11 minutes; the confirmed rate is a monthly report. [Champion and challenger](07-ml/champion-challenger.md) and the [canary analysis](11-infrastructure/deployment.md) use leading measures only.

### 3. Amazon QLDB as the audit store (p.26)

**Brief.** "Write to an append-only data store (e.g., Amazon QLDB, Apache Kafka with infinite retention and immutable topics, or a custom implementation using a Merkle tree hash chain)".

**Why it is wrong.** AWS ended support for QLDB on 31 July 2025 and directs customers to Aurora PostgreSQL ([AWS migration guide](https://aws.amazon.com/blogs/database/migrate-an-amazon-qldb-ledger-to-amazon-aurora-postgresql/); [InfoQ, July 2024](https://www.infoq.com/news/2024/07/aws-kill-qldb)). The crisis of the scenario is in Q3 2025 (p.18), so the service was retired when this platform would be designed. A seven-year audit store cannot rest on a retired service.

**Correction.** An append-only table in PostgreSQL with a hash chain and signed Merkle roots, anchored daily in a second account with object lock.

**In this design.** [ADR-009](adr/ADR-009-audit-store-of-record-and-erasure.md) and the [audit service](06-compliance/audit-service-design.md); a running hash chain demo in `samples/audit/`.

### 4. "PCI DSS mandates ... network segmentation" (p.13)

**Brief.** "PCI DSS v4.0 mandates: encryption of cardholder data at rest and in transit, network segmentation, access controls, ..."

**Why it is wrong.** The standard says the opposite: segmentation "is not a PCI DSS requirement". It is recommended because it reduces the scope of the assessment, and when it is used it must be tested (11.4.5, every 12 months; for service providers every 6 months, 11.4.6). Source: [PCI DSS v4.0.1](https://www.middlebury.edu/sites/default/files/2025-01/PCI-DSS-v4_0_1.pdf), section "Segmentation", read on 2026-12-20. The other items in the sentence are required.

**Correction.** "PCI DSS recommends network segmentation to reduce the scope of the cardholder data environment; where it is used, it must be tested."

**In this design.** Segmentation is used to keep the card data environment small, and is tested: [PCI DSS mapping](10-security/pci-dss-mapping.md), first notes and 11.4.5; [mesh test](10-security/mesh-test-report.md), every caller against every method.

### 5. Tier 1 without Anomaly Detection (p.17 vs p.6)

**Brief.** p.6: "For the critical path - from transaction ingestion to risk decision - gRPC calls between the Rule Engine, Anomaly Detection, and Risk Scoring services must complete within a combined latency budget of 100 milliseconds". p.17: "Tier 1 (critical path: Transaction Ingestion, Rule Engine, Risk Scoring) requires RPO < 1 minute ... and RTO < 5 minutes".

**Why it is wrong.** Both passages define "the critical path", but with different members. Anomaly Detection is on it in p.6 and missing from tier 1 in p.17. If it had tier 2 recovery (RTO 30 minutes), every decision during a failover would run without ML. p.25 calls that a degraded mode (rule-only scoring with a stricter threshold), not normal service. The same holds for Graph Analysis, which the saga of p.31 places before the decision.

**Correction.** Tier 1 contains every service that answers on the decision path: gateway, ingestion, rule engine, feature store, anomaly detection, graph analysis, risk scoring, customer profile.

**In this design.** [ADR-029](adr/ADR-029-failover-and-error-budget.md), decision 3; [DR plan](13-dr/dr-plan.md).

## Further findings

| # | Page | Finding | Evidence | Correction and where it is applied | Confidence |
|---|---|---|---|---|---|
| 6 | p.17 | DR site in Singapore for Indian payment data | RBI: payment data is stored only in India; data processed abroad is deleted there within one business day or 24 hours ([RBI FAQ](https://www.rbi.org.in/Scripts/FAQDisplay.aspx?Id=130)). A standby replica in Singapore stores it | Second region in India (Hyderabad); Singapore is its own cell for its own market. [ADR-019](adr/ADR-019-one-cell-per-jurisdiction.md) | High |
| 7 | p.26 | A hash chain called a "Merkle tree" | Point (3): "chain it to the previous entry (Merkle tree) ... verifying the hash chain from the genesis block". A chain links each entry to the one before; a Merkle tree hashes pairs up to one root. A chain needs every entry back to genesis to prove one record; a tree needs about log2(n) hashes | Both, each for its job: the chain for order and completeness, Merkle trees per segment for short proofs. [Audit service](06-compliance/audit-service-design.md) | High |
| 8 | p.24 | Cosmos figures | "14,849 fraudulent ATM withdrawals across 28 countries" and "approximately 36 hours". Reports: about 12,000 Visa withdrawals abroad and 2,849 RuPay withdrawals in India, in about two hours on 11 August ([KrebsOnSecurity](https://krebsonsecurity.com/2018/08/indian-bank-hit-in-13-5m-cyberheist-after-fbi-atm-cashout-warning/), [Security Affairs](https://securityaffairs.com/75406/cyber-crime/cosmos-bank-cyberheist.html)). Totals agree | Both versions computed in the [Cosmos case](14-case-studies/cosmos.md#what-it-would-have-changed) | Medium-high |
| 9 | p.13 | RBI reporting threshold "2 lakh INR for card fraud" | [RBI Directions of 31 July 2026](https://www.rbi.org.in/Scripts/NotificationUser.aspx?Id=13641), para 49: a fraud return for every case, "irrespective of the amount involved", within 14 days | Every confirmed fraud is reported. [Compliance by jurisdiction](10-security/compliance.md) | High (now outdated) |
| 10 | pp.6-7 vs p.30 | Topic names | pp.6-7: `transactions.raw`, `audit.events`, `notifications.outbound`; p.30: `fraud.transactions.raw`, and the convention domain.entity.action, which neither form follows | p.30 form with the prefix `fraud.`. [Kafka topology](04-events/kafka-topology.md) | Medium |
| 11 | p.7 | Fraud Investigation Saga calls a "Card Management Service" | No context list (pp.5, 28-29) has it; p.5 allows 8 to 12 services | A module of case management that sends commands to the issuer's card system. [Service decomposition](03-architecture/service-decomposition.md), BD5 | Medium |
| 12 | p.11 vs p.33 | `shared_phone` and `linked_via_transaction` relationships | Named on p.11; the edge list of pp.33-34 has neither | Derived from `REGISTERED_PHONE` and from payments. [Graph design](08-graph/graph-design.md) | Medium |
| 13 | p.34 vs p.33 | Full-text index on `merchant_name` | The Merchant node has `name` (p.33) | Index named `merchant_name` on `Merchant.name`. [Schema](08-graph/schema.md) | Medium |
| 14 | p.11 | "Modularity threshold for flagging a community" | Modularity measures the division of the whole graph, not one community; in our data it is 0.997 every night | Flag on size, density and known fraud inside the community. [Graph design](08-graph/graph-design.md#communities-and-the-modularity-threshold) | Medium-high |
| 15 | pp.18, 37, 43 | Dangling references to Part F | pp.18 and 37 refer to assessment criteria and penalties in Part F; p.43 has neither (the 2% penalty is on p.27). 1000 points by level (p.20) and by seven dimensions (p.43) are not mapped | Both used in the [rubric self-review](RUBRIC_SELF_REVIEW.md) | Medium |
| 16 | p.1 vs p.39 | Part E title | Contents: "NO-CODE TOOLS & PLATFORMS GUIDE"; p.39: development tools for "a Software Engineer project" | p.39 followed | Medium |
| 17 | p.40 | Helm scope | Folder list: "Helm charts (for 2+ services)"; tools table: "Helm: Parameterised deployment for 1 service, Optional" | One chart (rule-engine) plus Kustomize for all 15 services. [Deployment](11-infrastructure/deployment.md) | Low-medium |

## Considered and not counted

- **100 ms (p.6) against 200 ms (p.15).** p.6 limits the gRPC calls from ingestion to decision; p.15 limits "the entire pipeline". Both can hold; the [latency budget](03-architecture/latency-budget.md) uses both.
- **RPO under 1 minute with asynchronous replication across regions (p.17).** "Synchronous" applies inside the region; asynchronous replication with lag below a second meets 1 minute. The [DR plan](13-dr/dr-plan.md) measures the lag as an SLI.
- **Variational autoencoders as generative (p.10).** Correct.
- **Typos:** p.10 heading, p.29 "SLAS", p.30 "OPENAI" for OpenAPI; p.18 "built in 2012" and "over 12 years" against a 2025 crisis (12 to 13 years, so not wrong).
- **Seven-year RBI retention (pp.4, 26).** Not found in a primary source (the PMLA rules say 5 years, [FIU-IND](https://fiuindia.gov.in/files/FAQs/FAQs.html)); 7 years is longer, so following it breaks nothing.
