# Event Storming: API security

Generated from configs/events/event-model.yaml. 4 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_ApiClient["Aggregate: ApiClient (api-gateway)"]
    C_AuthenticateClient["AuthenticateClient"]:::cmd
    C_AuthoriseRequest["AuthoriseRequest"]:::cmd
    C_LimitRate["LimitRate"]:::cmd
    C_TightenRateLimits["TightenRateLimits"]:::cmd
    E_client_authentication_failed(["client_authentication_failed"]):::evt
    E_access_denied(["access_denied"]):::evt
    E_rate_limit_exceeded(["rate_limit_exceeded"]):::evt
    E_adaptive_rate_limit_tightened(["adaptive_rate_limit_tightened"]):::evt
  end
  A_acquirer_client(["acquirer-client"]):::act
  T_AuthoriseRequest["system: api-gateway"]:::act
  T_LimitRate["system: api-gateway"]:::act
  T_TightenRateLimits["system: alert automation on fraud rate above 5%"]:::act
  C_AuthenticateClient --> E_client_authentication_failed
  C_AuthoriseRequest --> E_access_denied
  C_LimitRate --> E_rate_limit_exceeded
  C_TightenRateLimits --> E_adaptive_rate_limit_tightened
  A_acquirer_client --> C_AuthenticateClient
  T_AuthoriseRequest --> C_AuthoriseRequest
  T_LimitRate --> C_LimitRate
  T_TightenRateLimits --> C_TightenRateLimits
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
