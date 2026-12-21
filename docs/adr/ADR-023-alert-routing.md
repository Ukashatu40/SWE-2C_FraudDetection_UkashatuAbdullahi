# ADR-023: Alertmanager routes, PagerDuty escalates

Status: Accepted (Day 12)
Related: ADR-022, ADR-024, brief p.15, pp.22-23. Policy: [alerting.md](../12-observability/alerting.md)

## Context

The brief asks for four severities with different channels: P1 pages with escalation after 5 minutes, P2 goes to Slack with escalation after 30 minutes, P3 is a daily mail, P4 a weekly review (p.15). The Target case shows what happens when alerts are many, unrelated to each other and without an owner (p.22).

Two parts of this cannot be done by the usual pair of Prometheus and Alertmanager. Alertmanager can send and send again, but it does not know whether a person has reacted. Slack does not know that either.

## Decision

1. **Alertmanager decides who is told; PagerDuty decides what happens if nobody reacts.** P1 goes to PagerDuty with high urgency, escalation after 5 minutes.
2. **P2 goes to Slack and, at the same time, to a PagerDuty service with low urgency.** It calls nobody for 30 minutes. Whoever takes the incident stops the clock. This is how "Slack, escalation after 30 minutes" becomes possible.
3. **One cause, one page.** An alert names the alerts that are its consequences (`hides`). They keep firing and stay visible, but nobody is paged for them. An alert can only hide alerts of equal or lower urgency, and never in a circle. Both are checked.
4. **P3 and P4 are sent inside a time window** (daily, Mondays) and grouped into one mail.
5. **The source of an alert is one entry** in [alerts.yaml](../../configs/monitoring/alerts.yaml): query, severity, origin of the number, what it hides, and test data for "fires" and "stays silent". Rules, routes, runbook pages and tables are generated from it.
6. **An alert whose service is not built is written and tested, but not loaded.** Loaded, it would be silent for ever and look like protection.
7. **A heartbeat to a service outside of the platform.** It is an alert that always fires. Its silence is the alarm for a dead monitoring.

## Alternatives considered

- **Escalation in Alertmanager by repeating to a second receiver.** It would call the second person also when the first is already working.
- **P2 only in Slack.** Simple, and at night nobody reads it. The 30 minutes of the brief would have no meaning.
- **Alerts written in Grafana.** Then the alerts depend on the dashboards, and they cannot be tested with `promtool`.
- **PagerDuty groups the alerts.** Works, but it sees only times and texts. The knowledge that ingestion fails *because* risk-scoring fails belongs to the platform.
- **Every alert pages.** The way to the Target case.

## Consequences

- PagerDuty has to be set up by hand with two services per team. The 5 and 30 minutes are in [routing.yaml](../../configs/monitoring/routing.yaml) and in every runbook, but nothing checks the account.
- A wrong `hides` entry can hide a real second problem. While a P1 is open, the person on duty should therefore also look at the list of hidden alerts.
- A P3 that starts and ends between two mails is not in the mail. The dashboard shows it.
- If Prometheus stops, its alerts stay valid for up to 4 more minutes (found in the [test](../12-observability/alerting-test-report.md)). The outside service must wait 5 minutes before it calls, so a dead monitoring is noticed after about 10 minutes.
