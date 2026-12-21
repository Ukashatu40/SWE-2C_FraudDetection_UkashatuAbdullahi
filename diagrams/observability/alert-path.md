# Alert path

From a number to a person. Policy: [alerting.md](../../docs/12-observability/alerting.md), decision: [ADR-023](../../docs/adr/ADR-023-alert-routing.md).

```mermaid
flowchart LR
  subgraph cell["One cell"]
    S["Services, exporters<br/>read every 10 or 30 s"] --> P["Prometheus x 2<br/>recording and alert rules"]
    D["Detection probe<br/>6 known attacks, 1 honest payment<br/>every 5 min"] -->|ComputeScore| S
    D --> P
    P --> A["Alertmanager<br/>groups, hides consequences,<br/>removes doubles"]
    A -->|"ClientFraudRateHigh<br/>every 5 min"| G["gateway-guard<br/>halves the limit"]
  end
  A -->|P1| H["PagerDuty, high urgency<br/>calls at once"]
  H -->|"5 min without reaction"| H2["Second person,<br/>then incident manager"]
  A -->|P2| L["Slack #alerts"]
  A -->|P2| W["PagerDuty, low urgency<br/>does not call yet"]
  W -->|"30 min without reaction"| H2
  A -->|P3| M["Daily mail"]
  A -->|P4| R["Weekly mail, Monday"]
  A -->|"always"| O["Heartbeat service<br/>outside of the platform"]
  O -->|"5 min of silence"| H
  H --> B["Runbook"]
  L --> B
```
