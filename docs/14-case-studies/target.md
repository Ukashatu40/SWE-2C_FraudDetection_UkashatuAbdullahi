# Case study C1: Target, 2013 [PDF pp.22-23]

The facts are those of the brief. Checked on 2026-12-20 against the report of the US Senate committee (March 2014) and the press: about 40 million cards, up to 70 million customer records, the alerts of FireEye, the access through the HVAC supplier. The number of stores (1,797) was **not** confirmed by these sources.

## What failed

Nothing was missing in the detection. The malware was found and reported. It failed afterwards:

| What happened | What was missing | Our answer | State |
|---|---|---|---|
| thousands of alerts per day, nobody saw the important one | correlation | one incident per signature, see (a) | demo |
| an alert did not become a ticket | a path from alert to case | the incident opens the case by itself, with all facts | demo; case-management is not built |
| nobody was responsible | escalation by a machine | P1 to the security team, next person after 5 minutes | rules and routes built and tested |
| the malware had to be removed by hand in the stores | containment | a breaker around the terminal, see (c) | demo |
| the supplier had access that nobody watched | watching of partners | usual hours per client, `ClientReadsOutsideHours` (P2) | built and tested |

ShieldPay gets such reports only if a merchant or an acquirer sends them. The contract with large acquirers has to demand it (ASSUMED). The topic for the reports is not part of our topic list.

Diagram: [correlation](../../diagrams/observability/target-correlation.md).

## (a) Correlation

| Property | Value |
|---|---|
| Input | malware report: store, terminal, signature hash, time. Repeats of the same terminal count once |
| Rule 1 | 2 or more terminals of one store, same signature, 60 minutes ("multiple terminals [...] within an hour", p.22) |
| Rule 2 | 4 or more terminals of one store, **different** signatures, 60 minutes: malware that changes its hash (ASSUMED) |
| Rule 3 | the same **new** signature in 4 or more stores, 24 hours: a slow campaign with one terminal per store (ASSUMED) |
| Result | one incident per signature. Every further report is added to it and tells nobody again |
| State | two keys, per store and per signature. A single key cannot do it: with the store as key nobody sees the campaign |

**Why rule 3 asks for a new signature.** The first version did not. On an invented day with 3,000 ordinary reports it opened 136 incidents, each of them a P1. Old malware is in four stores on any day. So the design would have rebuilt the alert fatigue that it should cure. New means: not seen in the last 30 days.

## (b) Escalation

| Level | When | Who |
|---|---|---|
| `TerminalIncidentOpen` | the incident exists | P1: security person on duty, and a case |
| `TerminalIncidentSpreads` | more than 3 stores **or** more than 50 terminals [PDF p.23] | paged again as a campaign; the head of security after 5 minutes without reaction |

Each level is sent once. Runbooks: [open](../12-observability/runbooks/TerminalIncidentOpen.md), [spreads](../12-observability/runbooks/TerminalIncidentSpreads.md).

## (c) Breaker around a terminal

Like a circuit breaker, with one difference: it never closes by itself. A service recovers when it gets a rest, malware does not.

| State | Payments at this terminal | Leaves it |
|---|---|---|
| closed | screened as usual | incident opens |
| open | chip, contactless and stripe are declined, with the advice to use another way. The card must not touch the terminal | terminal was replaced, confirmed by two persons |
| trial | 20 chip payments, no stripe | after 20 payments |

- **What goes on:** UPI, payment links, online orders, and other terminals of the store. Blocking the whole merchant would punish the victim and invite merchants to hide an infection.
- **Cards that were used at the terminal since the first report** get the mark *exposed* on the watchlist. They get a step-up (WL-002) and are not blocked, because most of them will never be misused.
- **Place in our platform:** the list of blocked terminals is reference data, checked by ingestion before scoring. **Not built:** the list type for terminals does not exist in the contract yet.

## What it would have changed

SIMULATED, with an invented speed: a new store every 6 minutes, 10 terminals each, and 3,000 ordinary reports on the same day.

| | |
|---|---|
| Reports on this day | 22,504 |
| Incidents | 1 |
| Messages to people | 2 |
| First message after the first infection | 0.3 minutes |
| Call because of the campaign | 18 minutes, at the fourth store |

In the real case the first days went by with a few infected terminals as a test. Then rule 1 or 3 decides, and the result depends on one thing that no correlation can replace: that the terminals report at all. Malware that hides from the scanner is seen only through the fraud with the stolen cards, weeks later, by the link "same store" in the [graph](../08-graph/graph-design.md).

## Demonstration

`python samples/cases/target_demo.py` runs correlation, escalation and breaker and checks their limits. It is part of the check runner.
