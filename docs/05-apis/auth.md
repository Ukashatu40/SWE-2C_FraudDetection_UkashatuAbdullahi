# Authentication and authorisation (Day 5)

Sources: p.14 (gateway authentication), pp.31-32 (roles in the rule lifecycle), p.26 (dual authorisation for the audit store). Labels: [PDF], [ENH], ASSUMED. This is a design, not a claim of compliance with any standard.

Flows as diagrams: [machine client](../../diagrams/security/03-auth-machine.md), [person](../../diagrams/security/04-auth-person.md), [API key](../../diagrams/security/05-auth-api-key.md), [decisions at the gateway](../../diagrams/security/06-gateway-decisions.md).

## 1. Principals

| Principal      | Examples                                                           | Authenticates with                                                      |
| -------------- | ------------------------------------------------------------------ | ----------------------------------------------------------------------- |
| Machine client | Acquirers, issuer core systems                                     | OAuth 2.0 client credentials, JWT access token (RS256) [PDF p.14]       |
| Person         | Fraud analyst, rule analyst, manager, director, compliance auditor | OpenID Connect, authorisation code with PKCE, JWT (RS256)               |
| Legacy client  | Acquirer not yet migrated                                          | API key plus IP allowlist [PDF p.14], submit-transaction only (ASSUMED) |
| Service        | Internal services                                                  | mTLS service identity and mesh policies ([design](../10-security/service-mesh.md)) |

## 2. Token rules

- Algorithm allowlist: RS256 only. Tokens with alg none or a symmetric algorithm are rejected.
- Signature checked against the identity provider's JWKS (cached, refreshed on an unknown key id).
- Required claims: iss, aud (the API gateway audience), sub, exp, iat, scope, and either client_id (machines) or roles (people).
- `markets` claim: ISO country codes the principal may access, used for market-level isolation (RBI and GDPR jurisdictions).
- Lifetimes (ASSUMED): machine access tokens 15 minutes; people 10 minutes with refresh through the identity provider session. Clock skew 60 seconds.
- The gateway forwards the JWT. The sidecar of the called service checks it again, removes it, and passes client, subject, scopes and markets as headers ([design](../10-security/service-mesh.md)).
- Client authentication at the token endpoint: `private_key_jwt`. The identity provider stores only a public key, so there is no shared secret to steal. Clients with the scope cards:pan also use mutual TLS, and their token is bound to the certificate (RFC 8705), so a stolen token alone cannot send card numbers.
- Revocation: tokens are short, so a normal change waits 15 minutes. In an emergency the client id is refused by a policy in the mesh, or the signing key is removed from the JWKS, which ends all tokens.
- The identity provider fills `markets`: for machines from the registration of the client, for people from their group. Nobody can ask for a market in the token request.

## 3. Scopes

| Scope               | Grants                                                             | Route                                                                                     |
| ------------------- | ------------------------------------------------------------------ | ----------------------------------------------------------------------------------------- |
| transactions:submit | Submit a transaction                                               | POST /api/v1/transactions                                                                 |
| cards:pan           | Send a card number instead of a network token ([ADR-018](../adr/ADR-018-card-data-boundary.md)) | POST /api/v1/transactions |
| risk:read           | Read the risk score and action                                     | GET /api/v1/transactions/{id}/risk-score; also the riskScore field in the submit response |
| risk:explain        | Read the full explanation                                          | includeExplanation=true on the same route                                                 |
| cases:read          | List cases                                                         | GET /api/v1/cases                                                                         |
| cases:decide        | Decide a case                                                      | PUT /api/v1/cases/{id}/decision                                                           |
| rules:read          | List rules                                                         | GET /api/v1/rules                                                                         |
| rules:write         | Create a draft rule                                                | POST /api/v1/rules                                                                        |
| rules:review        | Reserved: move a rule from review to approved-for-director (Day 7) | none yet                                                                                  |
| rules:approve       | Reserved: approve for activation (Day 7)                           | none yet                                                                                  |
| dashboard:read      | Dashboard metrics                                                  | GET /api/v1/dashboard/metrics                                                             |
| audit:read          | Questions of a regulator or assessor                               | GET /audit/v1/*                                                                               |

## 4. Roles to scopes

Rule roles follow the lifecycle in the brief: analyst creates, manager reviews, director approves (p.32).

| Role                         | Scopes                                                            |
| ---------------------------- | ----------------------------------------------------------------- |
| acquirer-client (machine)    | transactions:submit, risk:read (own transactions); cards:pan only by contract |
| issuer-core-system (machine) | risk:read                                                         |
| legacy-client (API key)      | transactions:submit                                               |
| fraud-analyst                | cases:read, cases:decide, risk:read, risk:explain, dashboard:read |
| rule-analyst                 | rules:read, rules:write                                           |
| rule-manager                 | rules:read, rules:review, dashboard:read                          |
| risk-director                | rules:read, rules:approve, dashboard:read                         |
| dashboard-viewer             | dashboard:read                                                    |
| compliance-auditor           | audit:read, cases:read, dashboard:read                            |
| platform-sre                 | no business scopes; operational tooling only, with masked data    |

## 5. Where each rule is enforced

| Layer        | Enforces                                                                                                                                                                                                                                              |
| ------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| API gateway  | Authentication, scope per route, risk:explain when includeExplanation=true, rate limits keyed by client or user, OpenAPI request validation                                                                                                           |
| Service mesh | Which service identity may call which service (least privilege), JWT re-validation                                                                                                                                                                    |
| Service      | Resource rules: market vs the markets claim; an acquirer reads only its own transactions; case assignment; field-level visibility (riskScore needs risk:read, explanation needs risk:explain, cardMasked needs cases:read; the PAN is never returned) |

Separation of duties: a rule's author, reviewer and approver must be three different people, enforced in rule-engine. Dual authorisation for audit-store maintenance is designed on Day 6 (p.26).

## 6. Behaviour choices

- GetRiskScore returns NOT_FOUND (404) for a transaction the caller does not own, so existence is not revealed.
- The legacy API key is bound to one client, one scope and an IP allowlist; stored hashed; rotated every 90 days (ASSUMED); disabled when the client migrates. The gateway replaces it by a token of the identity provider, so behind the gateway there is only one kind of identity.
- The 5 second risk score cache never shares an answer between two callers.
- Rate limits: per client for machines, per person for people. The limit of 50 per minute and IP counts only requests without valid credentials ([rate limiting](rate-limiting.md)).

## 7. Audit of access

Specified for fraud.audit.events (the gateway writes its part to a security log until the audit service exists): every authentication failure and authorisation denial (client id, no tokens), every explanation read (CARDHOLDER_DATA_ACCESS), every case decision (CASE_ACTION), every rule change (RULE_CHANGE).

## 8. Open items

- Closed on Day 10: card numbers ([ADR-018](../adr/ADR-018-card-data-boundary.md)), client authentication, revocation and the markets claim (section 2).
- The product for the identity provider is not chosen. Needed from it: RS256, `private_key_jwt`, tokens bound to a certificate, own claims per client. The gateway is tested with a stand-in.
- Audit query scope and dual authorisation (Day 6).
