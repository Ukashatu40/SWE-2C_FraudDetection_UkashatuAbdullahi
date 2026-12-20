# Event Storming: Customer profile

Generated from configs/events/event-model.yaml. 3 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_CustomerProfile["Aggregate: CustomerProfile (customer-profile)"]
    C_UpdateCustomerProfile["UpdateCustomerProfile"]:::cmd
    C_RegisterDevice["RegisterDevice"]:::cmd
    C_CorrectCustomerProfile["CorrectCustomerProfile"]:::cmd
    E_customer_profile_updated(["customer_profile_updated<br/>fraud.profiles.updates"]):::evt
    E_device_registered(["device_registered"]):::evt
    E_customer_profile_corrected(["customer_profile_corrected"]):::evt
  end
  T_CorrectCustomerProfile["saga: CardBlockingSaga"]:::act
  P_PO_DEVICE{"PO-DEVICE"}:::pol
  G_risk_decision_made(["risk_decision_made<br/>stage: decision"]):::ghost
  P_PO_PROFILE_DECISION{"PO-PROFILE-DECISION"}:::pol
  P_PO_PROFILE_CASE{"PO-PROFILE-CASE"}:::pol
  G_case_resolved(["case_resolved<br/>stage: case"]):::ghost
  P_PO_GRAPH_IDENTITY{"PO-GRAPH-IDENTITY"}:::pol
  GC_UpdateGraph["UpdateGraph<br/>stage: detection"]:::ghost
  P_PO_FEATURE_PROFILE{"PO-FEATURE-PROFILE"}:::pol
  GC_RefreshProfileFeatures["RefreshProfileFeatures<br/>stage: detection"]:::ghost
  C_UpdateCustomerProfile --> E_customer_profile_updated
  C_RegisterDevice --> E_device_registered
  C_CorrectCustomerProfile --> E_customer_profile_corrected
  T_CorrectCustomerProfile --> C_CorrectCustomerProfile
  P_PO_DEVICE --> C_RegisterDevice
  G_risk_decision_made --> P_PO_DEVICE
  P_PO_PROFILE_DECISION --> C_UpdateCustomerProfile
  G_risk_decision_made --> P_PO_PROFILE_DECISION
  P_PO_PROFILE_CASE --> C_UpdateCustomerProfile
  G_case_resolved --> P_PO_PROFILE_CASE
  E_customer_profile_updated --> P_PO_GRAPH_IDENTITY
  P_PO_GRAPH_IDENTITY --> GC_UpdateGraph
  E_customer_profile_updated --> P_PO_FEATURE_PROFILE
  P_PO_FEATURE_PROFILE --> GC_RefreshProfileFeatures
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
