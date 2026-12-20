# Day 10: Security Design

Commit tag: Day10_Security_Design
Date: 2026-12-20
Hours worked: [fill]

## Work done

- One model of who may talk to whom, built from the gRPC contracts, topics, routes and a file with zones. It generates the Istio configuration, the network policies, the Kafka permissions, the Vault policies, the communication matrix and the zone diagram
- A static check with 16 planted mistakes, a test with real traffic in a Kubernetes cluster with Istio, and a test of the policies in a real Vault
- Encryption strategy, key management, PCI DSS mapping with 37 requirements, compliance by jurisdiction with sources and a data map from the contracts
- card-core and transaction-ingestion: the platform now runs from the public contract to the graph
- ADR-018 card data, ADR-019 one cell per jurisdiction, ADR-020 mesh and keys
- Four statements of the brief checked against primary sources (E2 to E5 in the inconsistency log)

## Decisions

- Tokens first. A card number needs its own scope and a client certificate, and ends in the first service as a keyed hash
- A card keeps one name through key changes and across its tokens
- The second site of India is in India, not in Singapore as in the brief
- The mesh never retries, because the services already do
- One step from a confirmed fraudster always means at least a step-up, whatever the model says (ADR-015, point 7)
- The card key is in the memory of one service, so that Vault is not part of every payment

## Results

- Cluster: 238 combinations of identity and method, 20 allowed, 218 refused, as designed
- Vault: 455 combinations of service and path as designed
- Whole decision path p50 15 to 17 ms, p99 35 to 75 ms in four runs (MEASURED, one laptop, one caller, no sidecars)
- The card number was searched in PostgreSQL, Kafka and the log, and not found
- 176 tests and all 23 design checks pass

## Problems

- The cluster test found two mistakes that all static checks had passed: DNS was blocked for every service, and the sidecars were refused by the security level of the zones
- The rotation job could overwrite old key versions. Found while reading the policy, fixed with another right
- The first design of the key change could give a new card two names while old and new pods run together. The current version is now named in the key file, and a test covers it
- The second write of ingestion made the worst case of the path 103 ms. The deadline of ComputeScore went down from 70 to 66 ms, the worst case is 99 ms
- A very sure model outvoted the graph: score 1 from the model brought the device of a confirmed fraudster down to 29 of 1000. With complete inputs that payment would have been approved. The earlier smoke check only asked for a higher score and passed. A graph score from 800 now demands at least a step-up, and stopped fraud rises from 84.5% to 88.4% without more genuine step-ups (SIMULATED)
- One batch of the outbox was cancelled by the short time limit that is meant for payments. The relay has its own limit now
- `toString()` of a Protobuf message in Java shows fields that the contract marks as hidden

## Open

- With tails twice as long as planned, the path misses 100 ms (p99 up to 114 ms, SIMULATED)
- No customer-profile, device-risk provider or location database: automatic declines of fraud fall from 67.1% to 31.6% (SIMULATED)
- Not tested: exit gateway, TLS of databases and Kafka, logins through Kubernetes, time added by the sidecars
- The rules of Singapore are not checked, and every jurisdiction needs a legal review

## Next

- Day 11: gateway and rate limits
