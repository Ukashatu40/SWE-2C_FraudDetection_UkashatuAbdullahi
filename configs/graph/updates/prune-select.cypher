// GM-01 Edges whose last event is older than 180 days. {type} and {last} come from schema.yaml.
MATCH (a)-[r:{type}]->(b) WHERE r.{last} < $before AND coalesce(r.relationship_type, '') <> 'home'
RETURN elementId(r) AS id, labels(a)[0] AS from_type, coalesce(a.card_hash, a.customer_hash, a.account_id, a.merchant_id) AS from_ref, type(r) AS type,
       labels(b)[0] AS to_type, coalesce(b.device_fingerprint, b.ip_hash, b.address_hash, b.account_id, b.merchant_id) AS to_ref, properties(r) AS properties
LIMIT $batch
