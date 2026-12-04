# Day 5: API Contract Design (OpenAPI and Protobuf)

Commit tag: Day05_API_Contracts
Date: [fill]
Hours worked: [fill]

## Work done

- gRPC contracts: 12 services, 15 RPCs, with deadlines, retries, status codes (service-policies.yaml)
- Gateway routing table and transformation rules (routes.yaml, gateway-routing.md)
- OpenAPI 3.0 spec for the 7 required endpoints, generated schemas, examples (fraud-api.v1.yaml)
- Authentication and authorisation scheme (auth.md)
- Contract checkers: gRPC policies, routes, OpenAPI against protos
- ADR-006 (REST through gateway transcoding to gRPC)
- Day 4 patch: card_last4 added to TransactionCore

## Decisions

- REST at the edge is transcoded to gRPC; one proto contract
- Deadlines derive from the latency budget and are checked by script
- Retries only on UNAVAILABLE for idempotent calls
- Error body is google.rpc.Status JSON
- riskScore only for clients with risk:read; 404 for foreign transactions
- Auth scheme names: oauth2_client_credentials, oidc_jwt, api_key_legacy

## Blockers and open questions

- PAN on the public API (Day 10)
- Gateway product and transcoding support (Day 11)
- Per-IP limit for machine clients (Day 11)
- UPI payments without a linked card are not covered by the card-hash key

## Next

- Day 6: Event Storming (50+ events), three sagas with compensation, five CQRS read models
