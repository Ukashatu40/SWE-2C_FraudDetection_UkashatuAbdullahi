// GT-01 Triangulation [PDF p.12]: cards that share a device pay different merchants, and the goods go to one address.
// [ENH] The customers must be strangers: a family with one tablet and one home address has the same shape.
MATCH (x:PhysicalAddress {address_hash: $address}) WHERE COUNT { MATCH (x)<--(p:Card|Customer|Account) RETURN p LIMIT $scan } <= $caps.PhysicalAddress
MATCH (x)<-[:SHARED_ADDRESS {relationship_type: 'shipping'}]-(b:Card)-[:SHARED_DEVICE]->(:Device {device_fingerprint: $device})
WHERE b.card_hash <> $card AND EXISTS { (b)-[:TRANSACTED_WITH]->(n:Merchant)-[:SHARED_ADDRESS {relationship_type: 'ships_to'}]->(x) WHERE n.merchant_id <> $merchant }
  AND NOT EXISTS { (x)<-[:SHARED_ADDRESS {relationship_type: 'home'}]-(:Customer) }
WITH count(DISTINCT b) AS cards WHERE cards >= 1
RETURN 'GT-01' AS template, cards AS size
