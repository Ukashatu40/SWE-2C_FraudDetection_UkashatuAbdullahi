# Migration from the monolith (Strangler Fig)

Sources: pp.4-5 (Strangler Fig, anti-corruption layer), pp.18-19 (legacy state), p.17 (expand-contract). Labels: [PDF], TARGET, ASSUMED.

## 1. Rules of the migration

1. **One authority per transaction.** At any moment either the monolith or the new platform decides a transaction, never both. The router makes the choice from the card hash, so all transactions of one card go to the same side and velocity counts stay whole.
2. **Shadow before authority.** The new platform scores live traffic without influencing the outcome before it decides anything.
3. **Every step can be reversed** by changing a routing percentage, not by a deployment, until the step's exit gate is passed.
4. **Legacy models stop at the anti-corruption layer (ACL).** No new service reads Oracle or knows a legacy table, code or status [PDF p.5].
5. **No new rules in the monolith** once its rules are frozen, except an emergency rule, which is added on both sides.

## 2. Where the ACL sits

| Concern | Legacy side | New side | Owner |
|---|---|---|---|
| Transactions in | Legacy message or database change feed | `TransactionCore`, with the card number replaced by its HMAC hash at the boundary | transaction-ingestion |
| Decision out | Legacy flag or approve codes | `DecisionAction` mapped to legacy codes. Legacy has no step-up code: ASSUMED to map to review until the channel supports it | transaction-ingestion |
| Cases | Oracle case rows | `case_created`, `case_resolved` | case-management |
| Profiles | Oracle profile rows | `UpdateProfile` with optimistic versioning | customer-profile |

```mermaid
flowchart LR
  CH["Payment channels"] --> R{"Router by card hash"}
  R -->|"legacy share"| M["Legacy monolith"]
  R -->|"new share"| I["transaction-ingestion"]
  M -.->|"change feed"| A["Anti-corruption layer"]
  A -.->|"shadow copy"| I
  I --> D["Decision path"]
  D --> A2["ACL: decision mapping"]
  A2 --> CH
  M --> O[("Oracle 19c")]
```

## 3. Phases

Durations are ASSUMED. The exit gate decides when a phase ends, not the calendar.

| Phase | What moves | Monolith still does | Exit gate | Way back |
|---|---|---|---|---|
| 0. Foundations, 6 weeks | Kubernetes, Kafka, observability, CI/CD, router at 100% legacy, change feed | Everything | Router adds less than 5 ms p99 (TARGET); change feed reconciles with Oracle every day for 7 days | Remove the router |
| 1. Audit and reference data, 4 weeks | audit-compliance, reference-data | Decisions, cases | Hash chain verifies for 7 days; lists match Oracle | Monolith keeps its own copies |
| 2. Shadow decisions, 8 weeks | Full decision path on the shadow copy, 500+ rules moved to configuration | All authoritative decisions | Section 4 | Stop the shadow feed |
| 3. Cut-over by share, 8 weeks | Authority at 1%, 5%, 25%, 50%, 100% of cards, one market and channel at a time | The remaining share | Each step holds for 7 days inside the SLA with no rise in false positives | Set the share back; takes effect within a minute (TARGET) |
| 4. Cases and notification, 6 weeks | case-management, notification, analytics | Open legacy cases are finished where they started | No open legacy case older than 30 days | New cases go back to the monolith |
| 5. Retirement, 8 weeks | Historical data, reporting | Read-only, then off | No reads for 30 days; legal sign-off on the archive | Archive can be restored until sign-off |

Phase 2 comes before any cut-over because the 15-minute batch gap is the hole that attackers use [PDF p.19]. In shadow mode, new alerts can open a case for an analyst even while the monolith stays authoritative, so part of the benefit arrives early.

## 4. Moving more than 500 hard-coded rules

1. Inventory each switch branch with its trigger count over the last 90 days. Branches that never fire are listed for the risk team to retire, not migrated silently.
2. Express the rest in the Day 7 rule schema.
3. Replay the same transactions through both engines and compare rule by rule.
4. Sort each difference: a translation error (fix it), a legacy bug (the risk team decides), or an intended change (approved through the rule lifecycle).

Exit gate for Phase 2 (TARGET): at least 99.9% agreement on rule outcomes over 14 days, every remaining difference classified, and decision path p99 inside 100 ms.

## 5. Moving the data

The database holds 45 TB [PDF p.18]. Most of it is history that the decision path never reads, so it is not copied into the operational stores.

| Data | Approach |
|---|---|
| Profiles | Backfill, then keep current from the change feed until Phase 4 |
| Feature history (90 days) | Rebuilt from transactions by the offline feature job, which also tests that job |
| Confirmed fraud labels | Loaded for model training and for marking graph nodes |
| Open cases | Not moved |
| Old audit logs | Archived as they are, with one hash per file recorded in the new chain. The chain proves they were not changed after import. It cannot prove they were correct before |
| Other history | Exported to object storage and kept for the 7-year retention [PDF p.26] |

Schema changes in the new services use expand, migrate, contract [PDF p.17].

## 6. Risks

| Risk | Control | What remains |
|---|---|---|
| The two systems disagree during cut-over | One authority per card; daily reconciliation of decisions | Customers with two cards can be treated differently for some weeks |
| Attackers look for the weaker side | The share is assigned by a keyed hash, so a card's side cannot be predicted | Testing many cards can still reveal a pattern |
| Counters start empty when a card moves | Shadow traffic fills them before the card moves | None if shadow has run longer than the longest window (24 hours) |
| Two platforms cost more for a time | Phase gates; the one-off cost of the [cost model](../11-infrastructure/cost-model.md) counts the new platform for all 9.2 months beside the monolith | A slow phase 3 extends the double cost |
| The migration stalls halfway | Phase 5 has an owner and a budget from the start | Needs the Board's commitment |

## 7. Open items

- Oracle change feed: not priced in the [cost model](../11-infrastructure/cost-model.md). Debezium reading with LogMiner needs no licence beyond the database's; its XStream adapter would need a GoldenGate licence. Which one the issuer's Oracle licences allow is open.
- Whether each channel can accept a step-up response, which the legacy codes do not have.
- Peak overlap infrastructure: the one-off cost counts the full platform at 1x for the whole migration, an upper bound ([cost model](../11-infrastructure/cost-model.md)).
