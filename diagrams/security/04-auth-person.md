# Authentication of a person

OpenID Connect, authorisation code with PKCE. For analysts, rule managers, viewers and auditors. The role gives the scopes ([auth.md](../../docs/05-apis/auth.md), section 4).

```mermaid
sequenceDiagram
  autonumber
  actor A as Analyst
  participant B as Web application
  participant P as Identity provider
  participant E as api-gateway
  participant S as case-management

  A->>B: open
  B->>B: new secret (code_verifier) and its hash
  B->>P: login with the hash
  A->>P: password and second factor
  P-->>B: code, usable once
  B->>P: code and code_verifier
  P->>P: role of the person to scopes
  P-->>B: access token, 10 minutes, sub, roles, scope, markets
  B->>E: PUT /api/v1/cases/c-77/decision
  E->>E: token, scope cases:decide, limit per person
  E->>S: gRPC over mTLS, with the token
  S->>S: sidecar checks the token again
  S->>S: market and assignment of the case
  S-->>A: case updated
  Note over B,P: after 10 minutes a new token, as long as the session at the identity provider lives
```
