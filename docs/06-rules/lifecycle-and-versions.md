# Rule lifecycle and versions

Source: p.32. The states and transitions are in [lifecycle.yaml](../../configs/rules/lifecycle.yaml) and drawn in the [state machine](../../diagrams/rules/lifecycle.md). A check compares them with the event model, and a test compares them with the code.

## Who does what

| Step | Role | Safeguard |
|---|---|---|
| Create, submit | rule-analyst | a simulation report must be attached |
| Review or reject | rule-manager | never the author |
| Approve | risk-director | neither author nor reviewer |
| Activate | system | after 7 days in shadow, at the effective date |
| Deprecate, retire | rule-manager, system | a reason; retired rules are kept |

Every step is a domain event of rule-engine (rule_drafted to rule_retired in the [event model](../../configs/events/event-model.yaml)) and an audit entry of type RULE_CHANGE on fraud.audit.events. The steps have no topic of their own: no other service acts on them (Day 15 consistency check). The brief does not say what happens after a failed review. Here the rule returns to draft and loses its earlier review.

**Emergency.** During an attack 7 days of shadow are too long. An emergency rule still needs three people but skips the shadow period. It expires after 72 hours (ASSUMED) unless it passes the normal way in the meantime.

## Versions

- A version never changes. Any edit, even of the description, creates the next version and a new approval.
- Versions are never deleted. Each decision stores rule id, rule version and rule set version, so an old decision can be explained with the rule as it was.
- The **rule set** is the unit of activation: a named list of exact rule versions. All of it becomes valid, or none of it.

## Switching without a mixed state

Every pod receives the next rule set ahead of time and compiles it. A pod that cannot compile it reports this, and the release is stopped. The switch depends on the receive time of the transaction, not on the clock of the pod, so every pod uses the same rule set for the same transaction.

The set must reach all pods before its start time. The minimum lead time is 5 minutes (ASSUMED). A pod that missed it fails its readiness check.

This is blue-green for rules (p.17). Blue-green for the service itself is an Argo Rollouts release with a preview Service and a manual promotion ([deployment.md](../11-infrastructure/deployment.md), [ADR-028](../adr/ADR-028-environments-and-releases.md)).

## Rollback

Example: AMT-003 version 3 raises too many alerts. Version 2 was good.

1. The risk director issues RollbackRule for AMT-003 to version 2.
2. The system writes **version 4** with the content of version 2 and records where it came from. History stays linear, and nobody has to ask which "version 2" was running.
3. A new rule set with AMT-003@4 becomes valid after the lead time. Shadow is skipped, because this content was active before.
4. Transactions in flight finish on the old set.

If rules that depend on AMT-003 (chaining) would no longer fit, the new set does not compile and the rollback is refused with the names of these rules.

## Not built yet

The sample loads rules from files, and the lifecycle is a tested state machine in memory. Storage in PostgreSQL and the management API are specified (CreateRule, ListRules) and not implemented. The atomic switch between two rule sets is implemented and tested, but nothing delivers a new set to running pods yet, so the readiness check for a missed set does not exist either.
