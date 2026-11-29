# PDF inconsistency log v0.1

Working log. Nothing here is a confirmed embedded error. The brief never lists its five errors, so each entry is a candidate with page evidence. Strength is the author's judgement of how clearly the text contradicts itself.

## Internal contradictions

| # | Candidate | Evidence (page) | Strength |
|---|---|---|---|
| 1 | Decision latency targets disagree | p.6: critical path 100 ms p99. p.12: auto-approve and auto-decline under 100 ms. p.15: whole pipeline p99 under 200 ms, p95 under 150 ms. Also p.31 gives Rule Engine a 50 ms deadline and p.15 gives graph p99 50 ms, which exceeds 100 ms with 10 ms ML if sequential | Strong |
| 2 | Metrics that need fraud labels are defined on timescales shorter than label arrival | p.17 canary metrics significant in hours; p.15 detection rate measured monthly yet P1 alert below 80%; p.33 weekly detection-rate retrain trigger; p.31 daily model performance view; p.33 labels lag 30-90 days | Strong |
| 3 | Geo-velocity consumer partitioned by country | p.24 vs p.6-7 per-card ordering by card_number_hash | Medium-strong |
| 4 | Tier 1 RPO claim and tier membership | p.17: RPO under 1 minute via synchronous replication while cross-region replication is async; Tier 1 omits Anomaly Detection and Graph though p.6 puts Anomaly Detection on the critical path | Medium |
| 5 | Parallel vs sequential detection | p.10 ML runs in parallel with rules; p.31 saga is sequential; p.6 critical-path list omits Graph though p.12 Risk Scoring consumes it | Medium |
| 6 | Topic naming | pp.6-7 transactions.raw, audit.events, notifications.outbound vs p.30 fraud.transactions.raw, fraud.audit.events, fraud.notifications and stated convention domain.entity.action | Medium |
| 7 | Saga participants and order | p.7 Fraud Investigation Saga starts at a Card Management Service not present in any context list; step order differs from p.31 | Medium |
| 8 | Part E title | p.1 "NO-CODE TOOLS & PLATFORMS GUIDE" vs p.39 development tools guide that states it is a Software Engineer project | Medium |
| 9 | Dangling references and unmapped points | p.37 and p.18 cite assessment criteria and penalties in Part F; p.43 has neither; the 2% penalty is on p.27. 1000 points allocated by level on p.20 and by seven unweighted dimensions on p.43 with no mapping | Medium |
| 10 | Helm scope | p.40 repo list says Helm charts for 2+ services; p.40 tools table says Helm for 1 service, optional | Weak-medium |

Weaker items: typos (p.10 heading, p.29 "SLAS", p.30 "OPENAI" for OpenAPI); p.18 monolith built 2012 and "over 12 years" against a Q3 2025 crisis; SAR (p.4) vs STR (p.13) terminology; Day tags (p.38) vs Conventional Commits (p.40) is an ambiguity, not an error.

## External factual items (need an official source and date before use)

| # | Item | Where | Current state of checking |
|---|---|---|---|
| E1 | Amazon QLDB offered as an audit store | p.26 | Verified from AWS documentation and press: end of support 31 July 2025. Do not recommend it. Aurora PostgreSQL alone does not provide an immutable record, so a hash chain plus external WORM anchor is the design direction |
| E2 | RBI material (2 lakh INR card-fraud threshold p.13, 7-year retention pp.4, 26) | pp.4, 13, 26 | Unverified. RBI's site lists "Commercial Banks - Fraud Risk Management Directions, 2026" dated 31 July 2026 (RBI/DoS/2026-27/412), after the July 2024 Master Directions. Not yet read for changes |
| E3 | PCI DSS "mandates network segmentation" | p.13 | Unverified. Author understanding: segmentation is a scope-reduction measure, not a requirement. Check PCI SSC scoping guidance |
| E4 | PCI DSS v4.0 reference guide | p.42 | Unverified. Author understanding: v4.0.1 is the current version. Check PCI SSC document library |
| E5 | Singapore DR site vs RBI payment-data localisation | p.17 | Unverified. Check the RBI storage-of-payment-system-data circular and later clarifications |
| E6 | Cosmos Bank figure framing (14,849 "ATM withdrawals across 28 countries") | p.24 | Unverified. Author recollection: reported figures split international and domestic transactions. Check contemporary reports |

## Shortlist for ERROR_DETECTION.md (provisional)

Rows 1, 2, 3, 4 and 8 or 9, subject to a second full read and the checks above. If fewer than five hold up, ERROR_DETECTION.md will say so.
