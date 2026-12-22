# ADR-006: External REST through gateway transcoding to gRPC

- Status: Accepted (Day 5), confirmed on Day 11 ([ADR-021](ADR-021-edge-proxy.md))
- Date: 2026-12-01
- Source: [PDF] REST for external APIs, gRPC internally, gateway maps REST to gRPC (pp.6, 14, 31); [ENH] the design below.

## Context

The brief wants OpenAPI-described REST for external clients and gRPC between services, with a gateway layer that transforms requests. It also asks for consistent error formats and versioned paths.

## Options considered

| Option                                                                                             | For                                                                                                                                               | Against                                                                                                                                           |
| -------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------- |
| a. Gateway transcodes REST to gRPC; every external route has a gRPC method with an http annotation | One contract (proto) for REST and gRPC; deadlines and tracing flow through; services speak only gRPC; a checker can compare routes to annotations | Depends on gateway transcoding features; the error body follows google.rpc.Status, not RFC 9457; 64-bit integers appear as strings                |
| b. Each service hosts REST controllers; the gateway proxies HTTP                                   | Familiar; any error format                                                                                                                        | Two contracts (OpenAPI and proto) to keep in sync; double JSON handling on the decision path; does not match the brief's described transformation |
| c. A backend-for-frontend service translating REST to gRPC                                         | Full control of formats                                                                                                                           | Another service (the limit of 12 is reached) and another hop on the decision path                                                                 |

## Decision

Option a. Each external RPC carries a google.api.http annotation. configs/gateway/routes.yaml is checked against those annotations. The OpenAPI document (Day 5 part 2) describes the same routes and is validated against them.

## Consequences

- Six extra gRPC services exist only to sit behind routes; they are hosted by the owning service.
- JSON uses proto3 conventions (lowerCamelCase names, int64 as strings, enums as strings). The OpenAPI document must say so.
- Errors are google.rpc.Status JSON. A client wanting RFC 9457 would need a response transformation at the gateway; not planned.
- The Day 3 L3 diagrams change: REST controllers become gRPC services.

## How this will be validated

- check_grpc_contracts.py compares routes with annotations on every change.
- gateway_test.py sends every kind of mapping in docs/05-apis/gateway-routing.md through Envoy.
