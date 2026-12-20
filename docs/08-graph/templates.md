# Fraud topology templates

Source: p.12 (at least 3). Diagrams: [templates](../../diagrams/graph/templates.md). Cypher and results: [queries.md](queries.md). Limits: [policy.yaml](../../configs/graph/policy.yaml).

| Template | Shape | Condition against false alarms | Strength |
|---|---|---|---:|
| GT-01 Triangulation [PDF] | Cards A and B share a device, pay different merchants, and the goods go to one address | Nobody lives at the address, and it is not public | 0.6 |
| GT-02 Ring of synthetic identities | At least 3 customers share contact data | At least two kinds of data (phone and address, for example), and **all** accounts are younger than 150 days | 0.8 |
| GT-03 Money mule | An account gets money from at least 5 new payers within a day | It also passes money on. A shop also has new payers, but keeps the money | 0.7 |
| GT-04 Device farm | At least 5 cards start to use one device within 7 days | Counted by first use, so a family tablet with old cards does not match | 0.7 |

## Why GT-01 differs from the brief

p.12 describes it as: "Card A transacts with Merchant M, Merchant M ships to Address X, Address X also receives shipments from Merchant N paid by Card B, and Cards A and B share a Device D." A couple with one tablet and one home has exactly this shape.

| Version | Share of genuine deliveries that match (SIMULATED) |
|---|---:|
| As written | 9.03% |
| With our condition | 0.04% |

The price: a fraudster who sends goods to a real home is missed by this template. The device and the address can still be known from another case.

## How a template becomes part of a decision

1. It starts at the payment, not at the whole graph. So it needs only the device, address, customer or account of this payment.
2. A template runs only when the payment has what it needs. A card payment in a shop has no device, so GT-01 and GT-04 are left out.
3. All templates that run are sent as one query.
4. A match gives the reason code GRAPH_GT-01 to GRAPH_GT-04, and its name appears in the explanation.

A new template is one Cypher file and one entry in the policy. Only a new kind of parameter needs code.
