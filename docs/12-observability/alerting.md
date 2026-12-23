# Alerting

Sources: pp.15, 22, 23, 35. Decisions: [ADR-023](../adr/ADR-023-alert-routing.md), [ADR-024](../adr/ADR-024-detection-rate-alert.md). All alerts: [alerts.md](alerts.md). Runbooks: [runbooks](runbooks/README.md). Configuration: [alertmanager.yml](../../configs/prometheus/alertmanager.yml).

## Severities

| | Meaning | Who is told | Nobody reacts [PDF p.15] | Again |
|---|---|---|---|---|
| **P1** | customers or data are at risk now | PagerDuty, high urgency: calls at any time | second person after 5 minutes, incident manager after 10 | every hour |
| **P2** | will become a P1, or protection is weaker | Slack `#alerts` and PagerDuty with low urgency: no call at first | a person is called after 30 minutes | every 4 hours |
| **P3** | has to be repaired this week | one mail per day, 08:30 in India | - | in every daily mail |
| **P4** | costs and improvements | one mail per week, Monday | - | in every weekly mail |

Diagram: [alert path](../../diagrams/observability/alert-path.md).

P1 of the area *security* goes to the security team, everything else to operations.

### A test for every new alert

1. Can the person who is called do something now? If not, it is at most P3.
2. Does it describe what customers feel, or a cause? Causes page only if the effect comes later (Vault, certificates, disks).
3. Is it the consequence of another alert? Then that one gets a `hides` entry.
4. Where does the number come from? `basis` is the brief, an earlier day, or ASSUMED.

## Against alert fatigue

| Measure | How |
|---|---|
| Hide consequences | Some alerts hide others ([list](alerts.md#follow-up-alerts-that-are-hidden)). Example: if risk-scoring is gone, ingestion refuses payments, the error budget burns and the service is down. That is one page, not four. A hidden alert waits one evaluation longer than the alert that hides it (15 s on the decision path, 30 s elsewhere), so the cause reaches Alertmanager first; with equal waits the order would be chance and the consequence could page as well |
| Group | a P1 per alert name; P2 per alert name and area; P3 and P4 as a whole |
| Wait | `for` of 1 to 15 minutes, except where one event is enough (card number found, refused key) |
| Different limits for on and off | `ClientFraudRateHigh` begins above 5% and ends below 3%, so the limit of the client does not jump |
| A second window | the error budget has to burn in the long **and** the short window. So the alert ends soon after the repair |
| Test data | every alert has cases in which it must stay silent |

Aim: fewer than 2 pages per person and shift (ASSUMED). The infrastructure dashboard shows the open alerts over time. An alert that led to no action three times is changed or deleted.

## Machines that react

| Alert | Reaction | Ends |
|---|---|---|
| ClientFraudRateHigh | the gateway halves the limit of this client [PDF p.15] | when the alert ends, at the latest after 10 minutes without a message |
| TerminalIncidentOpen | the terminals are blocked, a case is opened ([Target case](../14-case-studies/target.md)). Not built | a person releases them |
| ModelInputDrift, ModelMissesFraud | a retraining starts ([monitoring of the models](../07-ml/monitoring.md)). Never a deployment | - |

## The detection rate

Labels arrive after 30 to 90 days, so there are two alerts ([ADR-024](../adr/ADR-024-detection-rate-alert.md)):

| | DetectionProbeFailed | DetectionRateBelow80 |
|---|---|---|
| Question | Do we still catch known attacks? | Did we catch the real fraud of that week? |
| Delay | 5 to 11 minutes | at least 30 days |
| Finds | empty windows, a bad rule set or model, a wrong limit | new kinds of fraud |
| Built | yes | alert and test yes; the metric comes from analytics, not built |

## Error budget

99.99% leaves 4.3 minutes per 30 days. Two speeds, with the multiples of the Google SRE workbook:

| Alert | Windows | Burns | Meaning |
|---|---|---|---|
| ErrorBudgetBurnsFast (P2) | 1 h and 5 min, or 6 h and 30 min | 14.4 times, or 6 times | 2% of the month in one hour, or 5% in six |
| ErrorBudgetBurnsSlowly (P3) | 3 days and 6 h | 1 time | the month will not be enough |

It is P2 and not P1, because `IngestionUnavailable` (more than 1% for 90 seconds) already pages for everything fast.

## Is the monitoring alive?

| Failure | Noticed by |
|---|---|
| Prometheus or Alertmanager is dead | the heartbeat ends. Prometheus gives its alerts 4 more minutes, the outside service waits 5, so about 10 minutes |
| one of the two Prometheus servers is dead | `TargetDown` of the other one |
| a rule fails, messages are not delivered | `MonitoringBroken` |
| a metric was renamed, its alerts are silent | `MetricMissing`, and the smoke test before the release |
| the probe is silent | `DetectionProbeSilent` |

## How it is tested

| Test | Shows |
|---|---|
| [check_monitoring.py](../../samples/monitoring/check_monitoring.py) | numbers of the brief, promises of earlier days, metrics and labels, runbooks, inhibition without circles and with the cause first |
| [rules_test.py](../../samples/monitoring/rules_test.py) | every alert with `promtool`: fires and stays silent. Then every limit is moved down by 40% and up by 60%, and the tests have to notice. They do for all limits of the brief and the fallbacks; `-v` lists the others |
| [alerting_test.py](../../samples/monitoring/alerting_test.py) | real Prometheus and Alertmanager: who is told what. [Report](alerting-test-report.md) |
| [smoke_test.py](../../samples/platform/smoke_test.py) | every metric marked *built* exists in the running services, with its labels |

Found by these tests:

- The cost alert could never fire, because its query joined series with different labels. `promtool` had passed it, as the test data had no `job` and `instance`.
- The alert on slow payments (`LatencySlaBreached`) could never fire either. Prometheus 3 stores the histogram limit 190 as `le="190.0"`, and the recording rule asked for `le="190"`. `promtool` passed it, because the test data was written by hand with `190`. Found by the smoke test: the panel "Slower than 200 ms" stayed empty with the running platform.

- The panel "Scores of 200 and more" showed 100% for both models, while 95% of the payments were approved. Micrometer does not count a value below 1 in the buckets of a `DistributionSummary`: a probability of 0.01 landed above the limit of 0.2. The score is now recorded in points (`model_score_points`, limits 200, 600, 800), and a unit test pins the buckets. Found by the pictures of the dashboards and the score buckets printed by the smoke test.

- A test of the probe failed once with NaN in every gauge. Micrometer holds the object behind a gauge only weakly; after a garbage collection the gauge reads NaN, which the alert on the probe takes for "no answer". All five such gauges (probe, model drift, circuit breaker, graph) now hold it strongly, and a test forces a collection.

Now every test series looks as Prometheus stores it: with `job` and `instance`, and limits as `190.0`.

## Open

- PagerDuty, Slack, the mail server and the heartbeat service are stand-ins in the tests. The escalation itself is not tested.
- 21 alerts wait for services that are not built ([alerts-planned.yml](../../configs/prometheus/alerts-planned.yml)).
- Most limits marked ASSUMED need some weeks of real data.
