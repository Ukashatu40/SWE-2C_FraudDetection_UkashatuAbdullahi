# Monitoring design

Sources: pp.8, 12, 15, 35. Parts: [alerting](alerting.md), [alerts](alerts.md), [dashboards](dashboards.md), [metrics](metrics.md), [runbooks](runbooks/README.md). Logs, traces and the service levels (Day 13): [logging](logging.md), [tracing](tracing.md), [SLA](sla.md).

## From the source to the screen

Everything is written once in [configs/monitoring](../../configs/monitoring) and generated from there:

| Source | Becomes |
|---|---|
| metrics.yaml: every metric with labels and state (built, external, planned) | [metric catalogue](metrics.md); checks for queries and for the running services |
| recording.yaml | [recording.yml](../../configs/prometheus/recording.yml) |
| alerts.yaml: query, severity, origin of the number, test data | [alerts.yml](../../configs/prometheus/alerts.yml), inhibition, tests, [alert catalogue](alerts.md) |
| runbooks.yaml | [49 runbooks](runbooks/README.md) |
| routing.yaml | [alertmanager.yml](../../configs/prometheus/alertmanager.yml) |
| scrape.yaml, and names and ports from the mesh | [prometheus.yml](../../configs/prometheus/prometheus.yml) |
| dashboards.yaml | [four JSON files for Grafana](../../configs/grafana) |

So a limit cannot differ between the alert, its runbook and the dashboard.

## Reading the metrics

| Class | Every | What | Why |
|---|---|---|---|
| decision path | 10 s | gateway, guard, ingestion, risk-scoring, the three engines, feature-store, customer-profile | P1 alerts look at 1 minute. A rate needs at least 4 values in its window |
| background | 30 s | case management, notification, analytics, audit, reference data | alerts look at 5 minutes and more |
| platform | 30 s | Kafka exporter, Kubernetes, Vault, Istio, the probe | every reading is work for the system behind it |

- **Prometheus has an identity in the mesh.** It may read `/actuator/prometheus` of every service and call nothing else (Day 10). It reads with the certificate that its sidecar writes to a file.
- **Envoy offers 3,068 series per pod (MEASURED). Only what is in the catalogue is kept.**
- **The Kafka exporter may only describe.** It sees names and numbers, never a message.
- **Two servers** read the same and send the same alerts. Alertmanager removes the doubles.
- **35 days** are kept ([size](metrics.md#size)), because the longest look back is 28 days. The yearly view of the service levels comes from the monthly reports of the [SLA](sla.md); a long-term metric store (Thanos or Mimir) is not built.
- **One monitoring per cell.** Metrics hold no personal data, but names of clients. Grafana chooses the cell as its data source.
- **No card, customer or payment id is a label.** The largest label is the rule (20) times the histogram limits.

## Two changes in the services

The first version of the alerts could not be calculated from the real metrics. Both were found with the saved output of the running platform:

| Missing | Now |
|---|---|
| Envoy's histogram had no limit at 150 and 200 ms, so "p95 above 150" would have been a guess between 100 and 250 | limits at 40, 140 and 190 ms: the service levels minus 10 ms for the gateway. The alert counts the share above the limit and needs no estimate of a quantile |
| the gRPC servers had only totals, the gateway had no count per client and route | histogram per method; `gateway_client_requests_total` for clients, not for people |

## Dashboards

Rules for all four ([details](dashboards.md)):

- One question per dashboard. The first row alone answers it.
- A limit is a dashed line and has its origin in the table.
- One axis per panel. A colour belongs to a name and does not move when a series disappears. Red, yellow and green mean good or bad and nothing else.
- P1 and P2 alerts appear as lines in all panels.
- A panel without its service says "service not built" and not 0. An empty panel is grey, never green or red: no data is not good news.

| Dashboard | Data | Picture |
|---|---|---|
| Transaction Processing | all panels live | [picture](pictures/fraud-transactions.png) |
| Fraud Detection | all but the panels that need labels | [picture](pictures/fraud-detection.png) |
| Case Management | one panel live; case-management is not built | [picture](pictures/fraud-cases.png) |
| Infrastructure | Java, database, circuits live; Kubernetes, Kafka and Vault need a cluster | [picture](pictures/fraud-infrastructure.png) |

The pictures show the running platform on a laptop with test traffic (`samples/platform/smoke.sh --dashboards`): 30 payments per second from four clients, 2% of them bursts of one card, 3% without a token. They prove that the queries work, and say nothing about production values. The curves start only when every 5-minute window is full; before, a rate grows with the history and not with the traffic.

What the pictures show, and why (SIMULATED, one laptop, run of 2026-12-21: 17,484 payments in 10 minutes):

| Seen | Reason |
|---|---|
| 3 payments of 17,484 without an answer, error budget 100% | in the run before, 1.3% had no answer and the budget was far below 0: ingestion answered 503 and the gateway 504, because the laptop also ran Prometheus, Grafana and Chrome. `ErrorBudgetBurnsFast` fired then, as it should |
| `ProfileFallback`, about 30 failed `GetProfile` calls per second, one open circuit | customer-profile is not built: ingestion uses the default profile for every payment |
| `FeatureStoreFallback`, `ModelInputsMissing`, `RuleEngineDegraded`, DEV-001 undecided for 99.9% | the device history comes from customer-profile. Without it, these inputs are missing for nearly every payment |
| `VaultUnavailable` | Vault does not run on the laptop |
| A certificate ends in 1 day | the smoke test makes its own certificates, valid for 2 days |
| Scores of 200 points and more: 2.0% for the champion, 2.6% for the challenger | the challenger would ask for more step-ups. That is what the shadow mode is for |

## Limits of this design

- Exporters, Kubernetes, Istio and Vault were not read here. Their metric names come from their documentation.
- Prometheus cannot find a single wrong decision. It sees rates. One payment is explained by the audit trail and by `GetDecisionExplanation`.
- The thresholds of a small client are weak: with fewer than 200 payments in 5 minutes no fraud rate is calculated.
