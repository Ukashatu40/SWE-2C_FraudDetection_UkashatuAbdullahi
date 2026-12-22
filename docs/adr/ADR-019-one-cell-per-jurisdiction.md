# ADR-019: One cell per jurisdiction

Status: Accepted (Day 10). The second sites and the failover are in [ADR-029](ADR-029-failover-and-error-budget.md) (Day 14)
Related: ADR-009, ADR-018, brief pp.13, 17. Rules: [compliance.md](../10-security/compliance.md)

## Context

The brief wants one architecture that satisfies PCI DSS, RBI and GDPR "simultaneously, with jurisdiction-based configuration" (p.13). It also wants Mumbai as the primary site and Singapore for disaster recovery (p.17).

These two do not fit together. The RBI requires payment data to be stored only in India. Data that is processed abroad must be deleted there within one business day or 24 hours, whichever is earlier ([RBI FAQ](https://www.rbi.org.in/Scripts/FAQDisplay.aspx?Id=130), read 2026-12-20). A standby database in Singapore is storage.

## Decision

1. **A cell is a complete installation** with its own cluster, databases, Kafka, keys and trust domain. There is one for India, one for the European Union and one for Singapore with Southeast Asia.
2. **A payment belongs to the cell of its market.** transaction-ingestion refuses payments of other cells. The list of markets and the legal rules of each cell are configuration, the code is the same.
3. **The second site is in the same jurisdiction.** For India it is Hyderabad, not Singapore. Singapore runs its own market.
4. **Only data without persons crosses a border:** rules, models, code, sums.

## Alternatives considered

- **One installation with a column for the jurisdiction.** Cheapest. Every query, backup, log and replica would have to respect the column for ever. One mistake is a violation, and a European erasure would run next to Indian records that must stay.
- **Singapore as the second site, deleting within 24 hours.** A standby that forgets everything each day cannot take over with limits, graph and history.
- **Singapore with encrypted data and the key in India.** Encrypted data is still stored data. The FAQ has no exception for it. Without the key the site could not take over either.

## Consequences

- Three cells cost more than one. Cells can have different sizes. The [cost model](../11-infrastructure/cost-model.md) has the figures per cell.
- A ring that works in India and Germany is seen as two. A shared list of confirmed devices would need a legal basis; it is not part of this design.
- A model that is trained in one cell may be used in another only if it contains no personal data. The gradient boosting models here store thresholds of features, not cards. Counsel has to confirm this.
- The wish of p.17 for a site in Singapore for India is not fulfilled on purpose. It is in the [inconsistency log](../02-requirements/PDF_INCONSISTENCY_LOG.md) as E5.
- Not built: cells, replication and routing. Built: the check in ingestion and its configuration.
