// GQ-01 Neighbourhood of a transaction, on the decision path.
// Two steps from the card: its devices and addresses, then the other people who use them. A third step reached fraud from
// a third of all genuine cards in the synthetic data, so it says nothing. Analysts use path-to-fraud.cypher for longer paths.
// Every step is bounded: at most $scan people are counted, and public nodes are not followed.
// Starts at what the transaction itself uses, so an edge that has not arrived yet does not matter.
// now: used by this transaction, or registered for the customer. The rest is the past of the card. A thief may have left it there.
CALL () {
  MATCH (n:Card {card_hash: $card}) RETURN n, 'SELF' AS rel, true AS now
  UNION MATCH (n:Customer {customer_hash: $customer}) RETURN n, 'SELF' AS rel, true AS now
  UNION MATCH (n:Device {device_fingerprint: $device}) RETURN n, 'SHARED_DEVICE' AS rel, true AS now
  UNION MATCH (n:IPAddress {ip_hash: $ip}) RETURN n, 'USED_IP' AS rel, true AS now
  UNION MATCH (n:PhysicalAddress {address_hash: $address}) RETURN n, 'SHARED_ADDRESS' AS rel, true AS now
  UNION MATCH (n:Account {account_id: $payee}) RETURN n, 'SAME_BENEFICIARY' AS rel, true AS now
  UNION MATCH (:Card {card_hash: $card})-[r:SHARED_DEVICE|USED_IP|SHARED_ADDRESS]->(n) RETURN n, type(r) AS rel, false AS now LIMIT 25
  UNION MATCH (:Customer {customer_hash: $customer})-[r:REGISTERED_PHONE|REGISTERED_EMAIL|SHARED_ADDRESS]->(n) RETURN n, type(r) AS rel, true AS now LIMIT 25
}
WITH n, rel, any(x IN collect(now) WHERE x) AS now
WITH n, rel, now, COUNT { MATCH (n)<--(p:Card|Customer|Account) RETURN p LIMIT $scan } AS people, coalesce($caps[labels(n)[0]], 0) AS cap
CALL (n, people, cap) {
  // A node with more people than the cap is public (a mobile network, a parcel locker) and says nothing.
  WITH n WHERE people <= cap
  MATCH (n)<-[r]-(o:Card|Customer|Account)
  WHERE NOT coalesce(o.card_hash = $card, false) AND NOT coalesce(o.customer_hash = $customer, false)
  RETURN count(DISTINCT o) AS others,
         count(DISTINCT CASE WHEN o.fraud_label = 'confirmed' THEN o END) AS confirmed_others,
         count(DISTINCT CASE WHEN o.fraud_label = 'compromised' THEN o END) AS compromised_others,
         count(DISTINCT CASE WHEN coalesce(r.first_shared_at, r.first_at, r.registration_date) >= $growth_since THEN o END) AS new_others
}
RETURN labels(n)[0] AS type, coalesce(n.device_fingerprint, n.ip_hash, n.address_hash, n.phone_hash, n.email_hash, n.account_id, n.card_hash, n.customer_hash) AS ref, rel, now, people > cap AS public,
       n.fraud_label AS label, others, confirmed_others, compromised_others, new_others,
       n.community_id AS community_id, n.community_suspicion AS community_suspicion, n.centrality_rank AS centrality_rank
