// GT-02 Ring of synthetic identities [PDF p.11]: new customers that share at least two kinds of contact data.
MATCH (me:Customer {customer_hash: $customer})-[:REGISTERED_PHONE|REGISTERED_EMAIL|SHARED_ADDRESS]->(e) WHERE COUNT { MATCH (e)<--(p:Card|Customer|Account) RETURN p LIMIT $scan } <= $caps[labels(e)[0]]
MATCH (e)<-[:REGISTERED_PHONE|REGISTERED_EMAIL|SHARED_ADDRESS]-(o:Customer) WHERE o <> me
WITH me, collect(DISTINCT o) AS others, count(DISTINCT labels(e)[0]) AS kinds WHERE kinds >= 2
WITH others + me AS ring WHERE size(ring) >= $ring_customers
  AND all(c IN ring WHERE EXISTS { (c)-[:LINKED_ACCOUNT]->(a:Account) WHERE a.opened_at >= $young_since })
RETURN 'GT-02' AS template, size(ring) AS size
