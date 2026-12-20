# Fraud graph: nodes and edges

```mermaid
flowchart LR
  classDef person fill:#1168bd,stroke:#0b4884,color:#fff
  classDef shared fill:#b45309,stroke:#7c2d12,color:#fff
  classDef shop fill:#6b7280,stroke:#374151,color:#fff

  CU(["Customer"]):::person
  CA(["Card"]):::person
  AC(["Account"]):::person
  PH(["PhoneNumber"]):::shared
  EM(["Email"]):::shared
  AD(["PhysicalAddress"]):::shared
  DE(["Device"]):::shared
  IP(["IPAddress"]):::shared
  ME(["Merchant"]):::shop

  CU -->|"REGISTERED_PHONE"| PH
  CU -->|"REGISTERED_EMAIL"| EM
  CU -->|"SHARED_ADDRESS home"| AD
  CU -->|"LINKED_ACCOUNT owner"| AC
  CA -->|"LINKED_ACCOUNT card"| AC
  CA -->|"SHARED_ADDRESS shipping"| AD
  CA -->|"SHARED_DEVICE"| DE
  CA -->|"USED_IP"| IP
  CA -->|"TRANSACTED_WITH"| ME
  ME -->|"SHARED_ADDRESS ships_to"| AD
  AC -->|"SAME_BENEFICIARY"| AC
```

Blue: people and their accounts. Orange: things that two people can share. A link between two people always goes over an orange node, or over a transfer between two accounts. Merchants are never followed, because almost everybody shares a supermarket.

Properties: [schema](../../docs/08-graph/schema.md).
