# Audit service: hash chain and Merkle segments

Generated from configs/audit/audit-design.yaml.

```mermaid
flowchart LR
  subgraph S1["Segment k: up to 100000 entries"]
    E1["entry 1<br/>hash = SHA-256 of entry and previous_hash"] --> E2["entry 2"] --> E3["entry ..."] --> E4["entry n"]
    E1 -.-> M["Merkle tree over entry hashes<br/>root, proof depth 17"]
    E2 -.-> M
    E3 -.-> M
    E4 -.-> M
    M --> SG["signed header<br/>root, previous segment root, signature"]
  end
  PREV["Segment k minus 1<br/>signed header"] --> SG
  G["Genesis: sequence 0<br/>previous_hash of 32 zero bytes"] --> E1
  SG --> NEXT["Segment k plus 1<br/>header links to this root"]
  SG --> ANC["Daily root copied to the anchor bucket"]
```
