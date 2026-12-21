# Day 12: Monitoring Design

Commit tag: Day12_Monitoring_Design
Date: 2026-12-21
Hours worked: [fill]

## Work done

- One source for monitoring: metric catalogue, recording rules, 75 alerts with test data, routing, scraping, four dashboards, 49 runbooks. A generator writes the files of Prometheus, Alertmanager and Grafana and the documents
- A checker with 26 planted mistakes: numbers of the brief, alerts promised on Days 7, 8 and 11, metrics and labels, runbooks, inhibition
- `rules_test.py`: every alert with `promtool`, 180 cases, and every limit moved by -40% and +60% to see whether the tests notice; every route with `amtool`
- `alerting_test.py`: real Prometheus and Alertmanager with stand-ins for PagerDuty, Slack, mail and the gateway, 20 checks
- Detection probe: a small service that replays six known attacks and one honest payment every 5 minutes (ADR-024)
- Services changed for the alerts: histogram limits at the SLA in Envoy and in all gRPC servers, a counter per client and route in the guard, usual access hours of partners
- Rights for the probe and the Kafka exporter in the mesh, the network policies and the Kafka ACLs, with checks
- Target case: correlation, escalation and a breaker around terminals, as a demo with an invented day
- ADR-023 (routing and escalation), ADR-024 (detection rate), breach notices in the compliance page, runbook for a leaked card key

## Decisions

- P2 goes to Slack and to PagerDuty with low urgency. Only a tool that knows who took an incident can escalate after 30 minutes
- The detection rate gets two alerts: a replay of known attacks now, and the true rate after 30 days
- An alert names the alerts that are its consequences. One cause, one page
- Alerts for services that are not built are written and tested, but not loaded
- The share of slow payments is counted against histogram limits, not estimated from a quantile

## Results

- Mutation test: the tests notice all moved limits of the brief and the fallbacks, 130 of 150 in total
- Target demo: 22,504 reports in a day become one incident and two messages; the security team is called 18 minutes after the first infection (SIMULATED)
- Alert path: a P1 pages once, its consequence is hidden, the gateway gets its message every few minutes, P3 arrive in one mail, P4 wait for Monday
- 220 Java tests, 28 design checks; gateway test 37 checks, mesh test 238 calls, smoke test with dashboards all passed

## Problems

- `LatencySlaBreached` could never have fired: Prometheus 3 stores the histogram limit 190 as `190.0`. Found because a panel stayed empty with the running platform. The tests now use stored labels
- `CostOverBudget` could never have fired either: its query joined series with different labels. promtool passed it because the test data had no `job` and `instance`
- The first version of the Target correlation produced 136 false P1 on an ordinary day, the alert fatigue the case is about. Only new signatures now count across stores
- The smoke test crashed in a child process on macOS when it started containers while gRPC was running (gRPC fork support is now off)
- The first pictures of the dashboards were empty: the picture was taken while Grafana laid out the grid again. The script now waits for a stable layout and stays inside the window
- An empty panel showed "no data" in green or red, depending on its lowest limit. Empty panels are now grey
- The panel of model scores showed 100% above 200 points for both models. Micrometer does not count values below 1 in its buckets, so every probability landed above 0.2. Scores are now recorded in points, with a unit test
- Tables split one rule into two rows, because two recording rules differ in `__name__`. It is now removed before the merge
- A probe test failed once: every gauge read NaN. Micrometer holds the object of a gauge weakly, and a garbage collection had removed it. All five gauges of this kind now hold it strongly; a test forces a collection and failed without the fix

## Open

- PagerDuty, Slack, mail and the heartbeat service are stand-ins. The escalation itself is not tested
- 21 alerts wait for services that are not built; exporters, Kubernetes, Istio and Vault metrics were not read here
- The list type for blocked terminals does not exist in the contracts
- Most limits marked ASSUMED need weeks of real data

## Next

- Day 13: logging, tracing, SLA document
