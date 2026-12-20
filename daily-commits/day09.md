# Day 9: Graph Analysis Design

Commit tag: Day09_Graph_Analysis_Design
Date: 2026-12-20
Hours worked: [fill]

## Work done

- Graph schema with the 9 node types and 8 edge types of the brief, as configuration with constraints and indexes
- 7 Cypher queries and 4 fraud templates, each run on sample data with saved output
- graph-analysis: lookup, score, explanation, three Kafka consumers, nightly communities and centrality, pruning with archive, repair
- risk-scoring uses the graph; the smoke test now starts five services with Redis, Kafka and Neo4j
- Graph study on a month of synthetic data, latency measurement on 1 million cards, decision study repeated with the graph
- Design, templates, synchronisation, maintenance, ADR-016 and ADR-017
- Contract changes: delivery address, contact data of customers, what belongs to the fraudster in a case, matched templates

## Decisions

- Neo4j; a replica needs the paid edition
- Asynchronous update. The lookup starts at the payment itself, so it does not need its own edge
- Modularity decides about the whole result, conductance about one community
- The triangulation template of the brief matches families. Ours needs an address where nobody lives
- Centrality is shown to analysts and not scored
- A victim is not a suspect: links from the past of a card are reported, not scored

## Results

- 150 tests and all 20 design checks pass
- Fraud not approved at the same limits: 83.1% without the graph, 84.5% with it. Low and slow fraud declined: 22 and 37 of 85 (SIMULATED)
- ComputeScore with three engines p50 5.1 to 8.8 ms, p99 13.5 to 69 ms (MEASURED, one laptop, one caller, 4 runs)
- Lookup with 1 million cards p50 4.0 ms, p99 14.3 ms (MEASURED)

## Problems

- The first score raised 3.4% of genuine payments, mostly people who had been robbed. Now 0.02%
- With rules and model both down, a silent graph was enough to approve a payment. Found by a test, fixed with a minimum of a step-up
- Neo4j plans queries again when the graph grows, which takes longer than a decision may wait. Plans are now renewed outside of the decisions
- The community query was quadratic. It worked with 200 communities and not with 333,000
- The first latency run measured the database while it was still writing the loaded data to disk

## Open

- The laptop stores 1,940 payments per second in the graph, below the peak of 3,000. The target machine has to be measured
- One of four runs had 1,917 of 5,000 decisions without all engines. Not reproduced, cause unknown
- No replica, no ledger API for the daily comparison, no events from graph-analysis
- Rings in the data were built after the description in the brief, so finding them proves the queries and not the benefit
- One measurement machine, few callers

## Next

- Day 10: security design
