// Labels from closed cases and chargebacks. A node that already belongs to a fraudster stays so; a card of a victim can still become one.
// A node that is not there yet is created: when the graph is rebuilt, labels can arrive before the payments.
UNWIND $rows AS row
CALL (row) {
  WITH row WHERE row.type = 'Card' MERGE (n:Card {card_hash: row.ref}) RETURN n
  UNION WITH row WHERE row.type = 'Customer' MERGE (n:Customer {customer_hash: row.ref}) RETURN n
  UNION WITH row WHERE row.type = 'Account' MERGE (n:Account {account_id: row.ref}) RETURN n
  UNION WITH row WHERE row.type = 'Device' MERGE (n:Device {device_fingerprint: row.ref}) RETURN n
  UNION WITH row WHERE row.type = 'IPAddress' MERGE (n:IPAddress {ip_hash: row.ref}) RETURN n
  UNION WITH row WHERE row.type = 'PhoneNumber' MERGE (n:PhoneNumber {phone_hash: row.ref}) RETURN n
  UNION WITH row WHERE row.type = 'Email' MERGE (n:Email {email_hash: row.ref}) RETURN n
  UNION WITH row WHERE row.type = 'PhysicalAddress' MERGE (n:PhysicalAddress {address_hash: row.ref}) RETURN n
}
WITH n, row WHERE coalesce(n.fraud_label, '') <> 'confirmed'
SET n.fraud_label = row.label, n.fraud_labelled_at = row.at
