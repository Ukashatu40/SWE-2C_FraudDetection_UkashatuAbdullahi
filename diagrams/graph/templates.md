# Fraud graph: topology templates

## GT-01 Triangulation

```mermaid
flowchart LR
  A(["Card A<br/>this payment"]) -->|"pays"| M(["Merchant M"])
  B(["Card B"]) -->|"pays"| N(["Merchant N"])
  M -->|"ships to"| X(["Address X<br/>nobody lives here"])
  N -->|"ships to"| X
  A -->|"uses"| D(["Device D"])
  B -->|"uses"| D
```

## GT-02 Ring of synthetic identities

```mermaid
flowchart LR
  C1(["New customer 1"]) --> P(["Phone"])
  C2(["New customer 2"]) --> P
  C3(["New customer 3"]) --> P
  C1 --> A(["Home address"])
  C2 --> A
  C3 --> A
```

## GT-03 Money mule

```mermaid
flowchart LR
  P1(["New payer 1"]) --> M(["Mule account"])
  P2(["New payer 2"]) --> M
  P3(["New payers 3 to 5 or more"]) --> M
  M -->|"within a day"| B(["Next account"])
```

## GT-04 Device farm

```mermaid
flowchart LR
  C1(["Card 1"]) -->|"first use this week"| D(["One device"])
  C2(["Card 2"]) -->|"first use this week"| D
  C3(["Cards 3 to 5 or more"]) -->|"first use this week"| D
```

Conditions and results: [templates](../../docs/08-graph/templates.md).
