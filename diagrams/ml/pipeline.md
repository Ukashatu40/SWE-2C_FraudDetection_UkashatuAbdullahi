# Model pipeline, monitoring and retraining

```mermaid
flowchart LR
  HIST[("History with labels<br/>older than 90 days")] --> EXP["Export with the<br/>production feature code"]
  EXP --> TR["Train and calibrate<br/>split by time"]
  TR --> VAL{"Holdout:<br/>not worse?"}
  VAL -->|"no"| REJ["Rejected"]
  VAL -->|"yes"| PRE["Pre-production<br/>replay and load"]
  PRE --> SHA["Shadow<br/>7 days or more"]
  SHA --> APP{"Criteria met and<br/>risk-director approves?"}
  APP -->|"no"| REJ
  APP -->|"yes"| CAN["Canary, 5% of cards<br/>3 days or more"]
  CAN -->|"stop condition"| RB["Rollback"]
  CAN --> FULL["Champion"]
  FULL -.->|"problem"| RB
  FULL --> MON["Monitoring"]
  MON -->|"PSI above 0.25"| CHK{"Is the source<br/>of the data correct?"}
  CHK -->|"no"| FIX["Repair the source"]
  CHK -->|"yes"| EXP
  MON -->|"weekly detection below 90%"| EXP
  MON -->|"90 days"| EXP
```
