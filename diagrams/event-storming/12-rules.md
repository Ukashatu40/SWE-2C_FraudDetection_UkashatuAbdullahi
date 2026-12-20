# Event Storming: Rule lifecycle

Generated from configs/events/event-model.yaml. 10 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_Rule["Aggregate: Rule (rule-engine)"]
    C_CreateRule["CreateRule"]:::cmd
    C_SubmitRuleForReview["SubmitRuleForReview"]:::cmd
    C_ReviewRule["ReviewRule"]:::cmd
    C_RejectRule["RejectRule"]:::cmd
    C_ApproveRule["ApproveRule"]:::cmd
    C_ActivateRule["ActivateRule"]:::cmd
    C_DeprecateRule["DeprecateRule"]:::cmd
    C_RetireRule["RetireRule"]:::cmd
    C_RollbackRule["RollbackRule"]:::cmd
    C_SimulateRule["SimulateRule"]:::cmd
    E_rule_drafted(["rule_drafted"]):::evt
    E_rule_submitted_for_review(["rule_submitted_for_review"]):::evt
    E_rule_review_passed(["rule_review_passed"]):::evt
    E_rule_rejected(["rule_rejected"]):::evt
    E_rule_approved(["rule_approved"]):::evt
    E_rule_activated(["rule_activated"]):::evt
    E_rule_deprecated(["rule_deprecated"]):::evt
    E_rule_retired(["rule_retired"]):::evt
    E_rule_rolled_back(["rule_rolled_back"]):::evt
    E_rule_simulation_completed(["rule_simulation_completed"]):::evt
  end
  P_PO_ACTIVATE{"PO-ACTIVATE"}:::pol
  A_risk_director(["risk-director"]):::act
  A_rule_analyst(["rule-analyst"]):::act
  A_rule_manager(["rule-manager"]):::act
  T_RetireRule["schedule: expiry date"]:::act
  C_CreateRule --> E_rule_drafted
  C_SubmitRuleForReview --> E_rule_submitted_for_review
  C_ReviewRule --> E_rule_review_passed
  C_RejectRule --> E_rule_rejected
  C_ApproveRule --> E_rule_approved
  C_ActivateRule --> E_rule_activated
  C_DeprecateRule --> E_rule_deprecated
  C_RetireRule --> E_rule_retired
  C_RollbackRule --> E_rule_rolled_back
  C_SimulateRule --> E_rule_simulation_completed
  P_PO_ACTIVATE --> C_ActivateRule
  E_rule_approved --> P_PO_ACTIVATE
  A_risk_director --> C_ApproveRule
  A_rule_analyst --> C_CreateRule
  A_rule_manager --> C_DeprecateRule
  A_rule_manager --> C_RejectRule
  T_RetireRule --> C_RetireRule
  A_rule_manager --> C_ReviewRule
  A_risk_director --> C_RollbackRule
  A_rule_analyst --> C_SimulateRule
  A_rule_analyst --> C_SubmitRuleForReview
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
