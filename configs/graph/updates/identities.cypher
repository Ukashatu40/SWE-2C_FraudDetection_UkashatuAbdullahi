// Contact data of customers. The event carries the full current list, so whatever is missing from it has ended.
UNWIND $rows AS row
MERGE (u:Customer {customer_hash: row.customer})
WITH u, row
CALL (u, row) {
  MATCH (u)-[r:REGISTERED_PHONE|REGISTERED_EMAIL|SHARED_ADDRESS]->(n)
  WHERE r.relationship_type IS NULL OR r.relationship_type = 'home'
  WITH r, coalesce(n.phone_hash, n.email_hash, n.address_hash) AS ref
  WHERE NOT ref IN [p IN row.phones | p.ref] + [e IN row.emails | e.ref] + [a IN row.addresses | a.ref]
  DELETE r
}
FOREACH (p IN row.phones | MERGE (n:PhoneNumber {phone_hash: p.ref}) SET n.carrier = p.carrier, n.country = p.country MERGE (u)-[r:REGISTERED_PHONE]->(n) ON CREATE SET r.registration_date = row.at)
FOREACH (e IN row.emails | MERGE (n:Email {email_hash: e.ref}) SET n.domain = e.domain, n.disposable = e.disposable MERGE (u)-[r:REGISTERED_EMAIL]->(n) ON CREATE SET r.registration_date = row.at)
FOREACH (a IN row.addresses | MERGE (n:PhysicalAddress {address_hash: a.ref}) SET n.city = a.city, n.state = a.state, n.country = a.country, n.zip = a.zip MERGE (u)-[r:SHARED_ADDRESS {relationship_type: 'home'}]->(n) ON CREATE SET r.first_at = row.at)
