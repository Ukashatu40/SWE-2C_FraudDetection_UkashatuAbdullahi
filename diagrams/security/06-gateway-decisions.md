# Decisions at the gateway

The order of the checks for one request. Cheap checks come first, and a refused request never reaches a service. Design: [gateway-design.md](../../docs/05-apis/gateway-design.md).

```mermaid
flowchart TD
  A["Request, TLS 1.3"] --> B{"Path and method known?"}
  B -- no --> R404["404"]
  B -- yes --> C{"Valid token or API key?"}
  C -- no --> D{"Address under 50 per minute?"}
  D -- yes --> R401["401"]
  D -- no --> R429a["429"]
  C -- yes --> E{"Contract contains this route?"}
  E -- no --> R403a["403"]
  E -- yes --> F{"Client or person under its limit?"}
  F -- no --> R429["429 and Retry-After"]
  F -- yes --> G{"Endpoint and platform have room?"}
  G -- no --> R503["503 and Retry-After"]
  G -- yes --> H{"Kind of caller and scope right?"}
  H -- no --> R403["403"]
  H -- yes --> K{"Card number inside?"}
  K -- no --> J{"Body follows the schema?"}
  K -- yes --> L{"cards:pan and bound certificate?"}
  L -- no --> R403b["403"]
  L -- yes --> J
  J -- no --> R400["400"]
  J -- yes --> M{"Answer in the cache?"}
  M -- yes --> R200["200"]
  M -- no --> N{"Circuit closed?"}
  N -- no --> R503b["503"]
  N -- yes --> S["Service"]
```
