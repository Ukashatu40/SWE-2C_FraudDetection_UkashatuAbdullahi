# Domain glossary (Day 1)

82 terms. Page references are to brief 463549C. Definitions are working drafts: rewrite any you cannot explain unaided.

## Payments and cards

| Term                   | Definition                                                                                                                                                                     |
| ---------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| PAN                    | Primary Account Number, the 13 to 19 digit number on a payment card. PCI DSS requires it to be masked on display and protected at rest and in transit.                         |
| BIN                    | Bank Identification Number, the leading digits of the PAN that identify the issuer, card network and product. The Reference Data context maps BINs to issuer and country.      |
| MCC                    | Merchant Category Code, a four-digit code classifying a merchant's business. The brief's examples are 7995 gambling, 4829 wire transfer, 6051 cryptocurrency, 6050 quasi-cash. |
| Issuer                 | The bank that issues the card and carries the fraud risk for its cardholders. ShieldPay is an issuer.                                                                          |
| Acquirer               | The bank or processor that accepts card payments for a merchant and routes them to the card network.                                                                           |
| Payment aggregator     | A company that processes payments for many merchants under one account. The aggregator breach in the scenario exposed 12 million cards.                                        |
| Card-present (CP)      | A transaction where the physical card or a clone is used at a terminal such as a POS or ATM.                                                                                   |
| Card-not-present (CNP) | A transaction without the physical card: e-commerce, mobile commerce, mail or telephone order. The brief states CNP is about 75% of global card fraud.                         |
| EMV                    | The chip-card standard. It sharply reduced counterfeit fraud where chip use is high; magnetic-stripe fallback remains a weak point.                                            |
| UPI                    | Unified Payments Interface, India's real-time payment system, with its own fraud patterns: fake collect requests, malicious QR codes, PIN phishing.                            |
| RuPay                  | India's domestic card network, with its own BIN ranges and processing rules, handled alongside Visa and Mastercard.                                                            |
| Tokenisation           | Replacing a card number with a surrogate token. The brief says RBI required it for card-on-file data from October 2022, so models cannot depend on raw stored PANs.            |
| AFA                    | Additional Factor of Authentication, an RBI requirement for online card transactions, typically an SMS OTP. It adds SIM-swap and OTP-interception risk.                        |
| Step-up authentication | A challenge (OTP, biometric, question) used when risk is elevated but not high enough to decline. Score band 200 to 599 in the brief.                                          |
| Chargeback             | A dispute process where the issuer reverses a transaction. It is also the main source of confirmed fraud labels, which the brief says arrive 30 to 90 days late.               |

## Fraud types

| Term                      | Definition                                                                                                                                   |
| ------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------- |
| Account takeover (ATO)    | Stolen credentials used to make purchases or change account details.                                                                         |
| Enumeration attack        | Automated testing of many stolen card numbers with small transactions to find valid ones. Also called card testing.                          |
| Friendly fraud            | A genuine cardholder disputes a valid transaction to get a refund. Also called first-party or chargeback fraud.                              |
| Triangulation fraud       | A fraudster sells goods cheaply, buys them with stolen cards and ships to the buyer, so the buyer sees nothing wrong.                        |
| Synthetic identity fraud  | Fictitious identities built from real and invented data. In the scenario they built 90 days of spending history before a coordinated attack. |
| Money mule                | An account holder, knowing or not, who moves illicit funds between accounts. Betweenness centrality helps find them.                         |
| SIM-swap fraud            | The attacker moves the victim's phone number to a new SIM to receive OTPs.                                                                   |
| Skimming                  | Capturing card data with devices fitted to ATMs or POS terminals, then cloning the card.                                                     |
| Lost or stolen card fraud | Rapid spending with a physical card before the cardholder reports it.                                                                        |
| Fraud ring                | A group of linked identities, cards and devices acting together, often sharing a device, address, IP subnet or phone number.                 |

## Detection and machine learning

| Term                     | Definition                                                                                                                                                 |
| ------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Detection rate           | Share of confirmed fraud that the system flagged (recall on fraud). Brief target: above 95%, measured monthly against confirmed cases.                     |
| False positive rate      | Share of legitimate transactions wrongly flagged. Brief target: below 0.5%. ShieldPay went from 0.3% to 2.1%.                                              |
| Precision and recall     | Precision is the share of flagged transactions that were fraud. Recall is the share of fraud that was flagged. Accuracy alone misleads when fraud is rare. |
| Class imbalance          | Fraud is a tiny fraction of transactions, so a model that approves everything scores high accuracy while catching nothing.                                 |
| Velocity rule            | Flags too many transactions, merchants or too much value within a time window, such as more than 5 in 10 minutes from one card.                            |
| Impossible travel        | Transactions in places too far apart for the elapsed time, such as India and USA within 2 hours.                                                           |
| Watchlist                | A list of known bad entities (compromised cards, fraud merchants, botnet IPs) checked on each transaction.                                                 |
| Rule engine              | Evaluates configurable conditions against transaction data and applies actions: flag, block, score adjustment, notify, step-up.                            |
| Short-circuit evaluation | Stopping rule evaluation once the outcome is decided, to save latency. Rules run in priority order.                                                        |
| Shadow mode              | Running a new rule or model on live traffic without letting it affect decisions, to compare it with the current one.                                       |
| Backtesting              | Replaying a rule against historical data (30 days in the brief) to measure detection and false positives before activation.                                |
| Anomaly detection        | Finding transactions that deviate from normal behaviour, useful for patterns no rule covers yet.                                                           |
| Isolation forest         | Unsupervised model that isolates points with random splits. Anomalies need fewer splits.                                                                   |
| Autoencoder              | Neural network trained to reconstruct normal transactions. A large reconstruction error signals an anomaly.                                                |
| Feature store            | Store of precomputed model inputs. The brief uses two tiers: daily batch features and real-time features in Redis with a TTL.                              |
| Data drift               | Change in the distribution of model inputs over time, which can degrade a model without any error being raised.                                            |
| PSI                      | Population Stability Index, compares a feature's current distribution with a baseline. The brief alerts above 0.25.                                        |
| KS test                  | Kolmogorov-Smirnov test, compares two distributions. The brief uses it for drift in the risk score distribution.                                           |
| Champion-challenger      | The production model (champion) runs against shadow candidates (challengers) for at least 7 days before any promotion.                                     |
| SHAP                     | Method that attributes a prediction to input features. The brief asks for the top 5 contributing features per decision.                                    |
| LIME                     | Model-agnostic local explanation method, the brief's alternative to SHAP.                                                                                  |
| Risk score               | Composite score from 0 to 1000 combining rule, ML and graph signals.                                                                                       |
| Decision bands           | Score to action mapping: 0-199 approve, 200-599 step-up, 600-799 manual review, 800-1000 decline. Configurable by market, channel and card product.        |
| Explainability           | Being able to state why a decision was made: triggered rules, features, graph relationships and engine weights, stored for regulators and disputes.        |

## Graph analysis

| Term                          | Definition                                                                                                                              |
| ----------------------------- | --------------------------------------------------------------------------------------------------------------------------------------- |
| Property graph                | Data model of nodes and typed relationships with properties. Here: cards, accounts, devices, IPs, phones, emails, addresses, merchants. |
| Community detection (Louvain) | Groups densely connected nodes. A tight cluster weakly linked to the rest may be a fraud ring.                                          |
| PageRank                      | Scores node influence. A device or IP with high PageRank linking many unrelated accounts may be shared fraud infrastructure.            |
| Betweenness centrality        | How often a node lies on shortest paths between others. Bridge nodes may be mule accounts.                                              |
| Shortest path                 | Number of hops between a node and a confirmed fraud entity. Fewer hops means higher risk.                                               |

## Compliance

| Term                  | Definition                                                                                                                                              |
| --------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------- |
| PCI DSS               | Payment Card Industry Data Security Standard: protections for cardholder data (encryption, access control, vulnerability management, logging).          |
| RBI                   | Reserve Bank of India. Its rules on tokenisation, AFA and fraud reporting shape the design.                                                             |
| GDPR                  | EU data protection regulation: data minimisation, purpose limitation, right to erasure. The brief treats fraud prevention as a legitimate interest.     |
| Right to erasure      | The GDPR right to have personal data deleted. It conflicts with RBI retention, and the brief says to resolve this by jurisdiction.                      |
| Pseudonymisation      | Replacing identifiers with pseudonyms so records stay usable without identifying the person. The brief's way to reconcile audit retention with erasure. |
| STR                   | Suspicious Transaction Report, filed with the financial intelligence unit.                                                                              |
| FIU-IND               | Financial Intelligence Unit of India, which receives STRs.                                                                                              |
| Immutable audit trail | Append-only record of decisions and changes that cannot be altered, ideally tamper-evident through a hash chain.                                        |

## Architecture and operations

| Term                  | Definition                                                                                                                                 |
| --------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ |
| Monolith              | A single deployable unit. The legacy fraud system is a Java application deployed as WAR files on Tomcat.                                   |
| Microservice          | An independently deployable service that owns one bounded context and its data.                                                            |
| Bounded context       | A boundary inside which one domain model and one vocabulary are consistent.                                                                |
| Aggregate             | A cluster of objects treated as one unit for consistency, such as Transaction or FraudCase.                                                |
| Domain event          | A record of something that happened, named in the past tense, such as transaction_received.                                                |
| Command               | A request to do something, such as EvaluateRules, that may produce events.                                                                 |
| Policy                | A reaction rule in Event Storming: whenever event X happens, issue command Y.                                                              |
| Read model            | A view built from events to serve queries, such as a dashboard materialised view.                                                          |
| Event Storming        | Workshop method that maps events, commands, aggregates, policies and read models on a timeline.                                            |
| Anti-corruption layer | A translation layer that keeps a legacy data model from leaking into new services.                                                         |
| Strangler Fig         | Migration approach that replaces legacy functions one at a time behind an anti-corruption layer.                                           |
| Saga                  | A sequence of local transactions with compensating actions, used instead of a distributed transaction.                                     |
| CQRS                  | Command Query Responsibility Segregation: separate models for writes and reads.                                                            |
| Transactional outbox  | The event is written to an outbox table in the same database transaction as the state change, then published, so none is lost or invented. |
| Idempotent consumer   | Handles duplicate messages without repeating side effects.                                                                                 |
| Dead-letter queue     | A topic for messages that still fail after the retry limit, so they do not block the stream.                                               |
| Circuit breaker       | Stops calls to an unhealthy dependency and uses a fallback until it recovers.                                                              |
| mTLS                  | Mutual TLS: both sides authenticate each other. Istio can enforce it between all services.                                                 |
| SLO and error budget  | The SLO is a target for an indicator. The error budget is the allowed shortfall; when exhausted, deployments freeze (example on p.29).     |
| RPO and RTO           | Recovery Point Objective is how much data can be lost. Recovery Time Objective is how long recovery may take.                              |
