# Graph schema (generated)

Generated from configs/graph/schema.yaml by samples/graph/generate_graph_docs.py. Do not edit by hand. Source: pp.11, 33, 34. Decisions: [graph-design.md](graph-design.md).

Names come from p.33. [ENH] marks our additions. All identifiers are hashes: the graph holds no card number, phone number, email or street.

## Nodes

| Node | Key | Properties | Filled from |
|---|---|---|---|
| Card | card_hash | card_hash, bin, issuer, product_type, created_at | fraud.transactions.enriched |
| Account | account_id | account_id, type, status, opened_at | fraud.transactions.enriched (profile and UPI) |
| Customer | customer_hash | customer_hash, risk_tier | fraud.transactions.enriched, fraud.profiles.updates |
| Device | device_fingerprint | device_fingerprint, os, browser, first_seen | fraud.transactions.enriched |
| IPAddress | ip_hash | ip_hash, country, city, is_vpn, is_proxy, is_tor | fraud.transactions.enriched |
| PhoneNumber | phone_hash | phone_hash, carrier, country | fraud.profiles.updates |
| Email | email_hash | email_hash, domain, disposable | fraud.profiles.updates |
| PhysicalAddress | address_hash | address_hash, city, state, country, zip | fraud.transactions.enriched (shipping), fraud.profiles.updates (home) |
| Merchant | merchant_id | merchant_id, mcc, name, risk_category | fraud.transactions.enriched |

Every node can also have [ENH]:

| Property | Meaning |
|---|---|
| fraud_label | string: confirmed (belongs to a fraudster), compromised (card of a victim) |
| fraud_labelled_at | datetime |
| community_id | string, the smallest hash among its members, so that it stays the same from night to night |
| community_suspicion | float, 0 to 1 |
| centrality_rank | integer, 1 is the most central |

## Edges

| Edge | Between | Properties | Removed |
|---|---|---|---|
| TRANSACTED_WITH | Card -> Merchant | timestamp (datetime, last payment), amount (float, last payment in INR), channel (string, last payment), first_at (datetime [ENH]), transactions (integer [ENH]) | 180 days after the last event |
| SHARED_DEVICE | Card -> Device | first_shared_at (datetime), last_shared_at (datetime) | 180 days after the last event |
| SHARED_ADDRESS | Card -> PhysicalAddress<br>Merchant -> PhysicalAddress<br>Customer -> PhysicalAddress | relationship_type (string: shipping, ships_to, home), first_at (datetime [ENH]), last_at (datetime [ENH]) | 180 days after the last event, except home: when the registration ends, or with its owner |
| SAME_BENEFICIARY | Account -> Account | transfer_count (integer), first_at (datetime [ENH]), last_at (datetime [ENH]) | 180 days after the last event |
| LINKED_ACCOUNT | Customer -> Account<br>Card -> Account | link_type (string: owner, card), first_at (datetime [ENH]) | when the registration ends, or with its owner |
| USED_IP | Card -> IPAddress | timestamp (datetime, last use), session_duration (integer, seconds; a pause of 30 minutes starts a new session), first_at (datetime [ENH]) | 180 days after the last event |
| REGISTERED_PHONE | Customer -> PhoneNumber | registration_date (datetime) | when the registration ends, or with its owner |
| REGISTERED_EMAIL | Customer -> Email | registration_date (datetime) | when the registration ends, or with its owner |

## Indexes

Every node key has a uniqueness constraint, which is also its index. p.34 asks for card_hash, device_fingerprint and ip_hash; the updates need all of them.

| Index | Kind | On | Why |
|---|---|---|---|
| merchant_name | fulltext | Merchant.name | fuzzy search of analysts [PDF] |
| transacted_last | range | TRANSACTED_WITH.timestamp | pruning |
| device_last | range | SHARED_DEVICE.last_shared_at | pruning |
| address_last | range | SHARED_ADDRESS.last_at | pruning |
| beneficiary_last | range | SAME_BENEFICIARY.last_at | pruning |
| ip_last | range | USED_IP.timestamp | pruning |

The statements are in [schema.cypher](../../configs/graph/schema.cypher). graph-analysis runs them when it starts.
