# Authentication with a legacy API key

For clients that cannot use OAuth yet [PDF p.14]. Only for sending payments, never with a card number. The key ends at the gateway: behind it there are only tokens.

```mermaid
sequenceDiagram
  autonumber
  participant C as Legacy client
  participant E as Envoy
  participant G as gateway-guard
  participant P as Identity provider
  participant I as transaction-ingestion

  loop every 7.5 minutes per legacy client
    G->>P: token request, signed with the key of the gateway
    P-->>G: token for this client, scope transactions:submit
  end
  C->>E: POST /api/v1/transactions, X-API-Key
  E->>G: request, address
  alt hash known, not expired, address allowed
    G-->>E: allowed, replace the key by the token
    E->>I: gRPC with the token, checked by the sidecar like any other
    I-->>C: decision
  else otherwise
    G->>G: count against the address, 50 per minute
    G-->>C: 401, or 429
  end
```
