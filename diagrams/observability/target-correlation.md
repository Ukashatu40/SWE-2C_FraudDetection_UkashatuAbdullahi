# Target case: from a malware report to a blocked terminal

Text: [target.md](../../docs/14-case-studies/target.md). Runs in [target_demo.py](../../samples/cases/target_demo.py).

```mermaid
flowchart TB
  R["Malware report of a terminal<br/>store, terminal, signature, time"] --> K1["State per store<br/>last 60 minutes"]
  R --> K2["State per signature<br/>last 24 hours"]
  K1 --> Q1{"2 or more terminals<br/>same signature?"}
  K1 --> Q2{"4 or more terminals<br/>any signature?"}
  K2 --> Q3{"4 or more stores and<br/>signature is new?"}
  Q1 -->|yes| I["One incident per signature<br/>terminals, stores, first report, cards used"]
  Q2 -->|yes| I
  Q3 -->|yes| I
  I --> C["Case with all facts<br/>and P1"]
  I --> B["Terminals blocked<br/>cards marked as exposed"]
  I --> E{"more than 3 stores or<br/>more than 50 terminals?"}
  E -->|yes| S["Security team is called"]
  B --> W["Chip, contactless and stripe: declined<br/>UPI, payment link, other terminals: go on"]
  W --> T["Terminal replaced, confirmed by two persons:<br/>20 chip payments on trial, then normal"]
```
