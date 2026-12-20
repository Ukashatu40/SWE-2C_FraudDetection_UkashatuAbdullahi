# Authentication of a machine client

OAuth 2.0 client credentials [PDF p.14]. The client signs its login itself, so no shared secret exists. Design: [auth.md](../../docs/05-apis/auth.md).

```mermaid
sequenceDiagram
  autonumber
  participant C as Acquirer
  participant P as Identity provider
  participant E as Envoy (api-gateway)
  participant G as gateway-guard
  participant S as Sidecar of ingestion
  participant I as transaction-ingestion

  C->>P: token request with a JWT signed by the client (private_key_jwt)
  opt contract allows card numbers
    Note over C,P: over mutual TLS, so the token names the certificate (RFC 8705)
  end
  P-->>C: access token RS256, 15 minutes, client_id, scope, markets
  E->>P: public keys, every 5 minutes
  C->>E: POST /api/v1/transactions, TLS 1.3, token
  E->>E: signature, issuer, audience, dates
  E->>G: request, claims, certificate, address
  G->>G: limits, scope
  opt body contains a card number
    G->>G: scope cards:pan, and the certificate is the one in the token
  end
  G->>G: schema
  G-->>E: allowed
  E->>S: gRPC over mTLS, with the token
  S->>S: same checks again, scope for this method
  S->>I: client, subject, scopes, markets as headers, no token
  I-->>C: decision
```
