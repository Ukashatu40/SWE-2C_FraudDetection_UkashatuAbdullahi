# Model serving

```mermaid
flowchart LR
  RS["risk-scoring"] -->|"Score, 25 ms"| API
  subgraph AD["anomaly-detection, one pod"]
    API["gRPC adapter"] --> FA["Feature assembler<br/>40 values, medians for lost inputs"]
    FA --> RT{"Canary card?<br/>hash of the card"}
    RT -->|"95%"| CH["Champion"]
    RT -->|"5%, after approval"| CA["Canary"]
    CH --> EN["Ensemble<br/>stacking, novelty rule"]
    CA --> EN
    EN --> SH["SHAP, top 5"]
    SH --> API
    API -.->|"after the answer"| SW["Challengers in shadow"]
    API -.-> DW["Drift counters, 24 h"]
  end
  FA -->|"GetFeatures, 10 ms"| FS["feature-store"]
  REG[("Model registry")] -->|"at start: check hash,<br/>compare 100 examples, warm up"| AD
  DW -->|"every hour"| PR["Prometheus"]
```

Champion and canary are packages with two models each: gradient boosted trees and an isolation forest.
