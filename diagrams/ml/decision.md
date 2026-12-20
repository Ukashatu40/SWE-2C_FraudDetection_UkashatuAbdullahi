# From signals to a decision

```mermaid
sequenceDiagram
  participant I as transaction-ingestion
  participant R as risk-scoring
  participant E as rule-engine
  participant A as anomaly-detection
  participant G as graph-analysis
  I->>R: ComputeScore (66 ms)
  par at the same time
    R->>E: Evaluate (30 ms)
    E-->>R: score, rules, block or step-up
  and
    R->>A: Score (25 ms)
    A-->>R: score, top features
  and
    R->>G: AnalyseRelationships (35 ms)
    G--xR: late or open circuit
  end
  R->>R: combine what arrived
  R->>R: fallback: margin, stricter limit
  R->>R: minimum from rules and a strong graph signal
  R->>R: limits of the profile, explanation
  R-->>I: RiskDecision, degraded = true
```
