# ADR-012: Ports and adapters inside each service

Status: Accepted (Day 7)
Related: ADR-001, ADR-002 (service decomposition), C4 level 3 diagrams

## Context

Seven services will be built. The decision logic must be testable without servers, usable in the simulation as well as in production, and must survive a change of database or framework. ADR-002 sets the borders between services. This record sets the structure inside one.

## Decision

1. **Core modules** hold the domain logic in plain Java: features-core (windows) and rules-core (compiler, evaluator, lifecycle). No framework, network or metrics library.
2. **Each service** has three parts. `application` contains the use case and the ports, which are interfaces it owns. `adapter.in` translates from gRPC. `adapter.out` implements the ports for Redis, gRPC clients and metrics. The root package only wires them together.
3. **Dependencies point inwards.** ArchUnit tests fail the build when they do not. The rules live in one module, architecture-rules, so every further service gets them with one test.
4. **Generated Protobuf messages are allowed in the core.** This departs from the pure pattern. EnrichedTransaction is the published language of all services. A second class with the same 40 fields would need mapping on the hot path and could differ from the contract without anyone noticing.

## Alternatives considered

- Layers by technology (controller, service, repository): familiar, but business logic then tends to depend on the framework and the database classes.
- A shared library with common business logic for all services: couples their releases. Only technical code (grpc-support) and the two cores are shared.

## Consequences

- The simulation uses the production evaluator without starting Spring.
- More small files. For a service without logic of its own the pattern would be too much; it can then consist of adapters only.
