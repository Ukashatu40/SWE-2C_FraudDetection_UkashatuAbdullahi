// Transactions of one batch. A missing value is null. The Kafka position is saved in the same database transaction
// (offset.cypher), so a batch that Kafka delivers twice is counted once. A late transaction never overwrites a newer one.
UNWIND $rows AS row
MERGE (c:Card {card_hash: row.card})
  ON CREATE SET c.created_at = row.card_created_at
SET c.bin = row.bin, c.issuer = row.issuer, c.product_type = row.product
MERGE (m:Merchant {merchant_id: row.merchant})
SET m.mcc = row.mcc, m.name = coalesce(row.merchant_name, m.name)
MERGE (c)-[t:TRANSACTED_WITH]->(m)
  ON CREATE SET t.first_at = row.at, t.transactions = 0
SET t.transactions = t.transactions + coalesce(row.payments, 1), t.amount = CASE WHEN t.timestamp > row.at THEN t.amount ELSE row.amount END,
    t.channel = CASE WHEN t.timestamp > row.at THEN t.channel ELSE row.channel END, t.timestamp = CASE WHEN t.timestamp > row.at THEN t.timestamp ELSE row.at END
FOREACH (_ IN CASE WHEN row.device IS NULL THEN [] ELSE [1] END |
  MERGE (d:Device {device_fingerprint: row.device})
    ON CREATE SET d.first_seen = row.at
  SET d.os = row.os, d.browser = row.browser
  MERGE (c)-[r:SHARED_DEVICE]->(d)
    ON CREATE SET r.first_shared_at = row.at
  SET r.last_shared_at = CASE WHEN r.last_shared_at > row.at THEN r.last_shared_at ELSE row.at END)
FOREACH (_ IN CASE WHEN row.ip IS NULL THEN [] ELSE [1] END |
  MERGE (i:IPAddress {ip_hash: row.ip})
  SET i.country = row.ip_country, i.city = row.ip_city, i.is_vpn = row.is_vpn, i.is_proxy = row.is_proxy, i.is_tor = row.is_tor
  MERGE (c)-[r:USED_IP]->(i)
    ON CREATE SET r.first_at = row.at, r.session_duration = 0
  SET r.session_duration = CASE WHEN r.timestamp > row.at THEN r.session_duration WHEN duration.inSeconds(r.timestamp, row.at).seconds <= 1800 THEN r.session_duration + duration.inSeconds(r.timestamp, row.at).seconds ELSE 0 END,
      r.timestamp = CASE WHEN r.timestamp > row.at THEN r.timestamp ELSE row.at END)
FOREACH (_ IN CASE WHEN row.address IS NULL THEN [] ELSE [1] END |
  MERGE (a:PhysicalAddress {address_hash: row.address})
  SET a.city = row.city, a.state = row.state, a.country = row.address_country, a.zip = row.zip
  MERGE (c)-[r:SHARED_ADDRESS {relationship_type: 'shipping'}]->(a)
    ON CREATE SET r.first_at = row.at
  SET r.last_at = CASE WHEN r.last_at > row.at THEN r.last_at ELSE row.at END
  MERGE (m)-[s:SHARED_ADDRESS {relationship_type: 'ships_to'}]->(a)
    ON CREATE SET s.first_at = row.at
  SET s.last_at = CASE WHEN s.last_at > row.at THEN s.last_at ELSE row.at END)
FOREACH (_ IN CASE WHEN row.customer IS NULL THEN [] ELSE [1] END |
  MERGE (u:Customer {customer_hash: row.customer})
  SET u.risk_tier = row.risk_tier
  MERGE (k:Account {account_id: row.account})
    ON CREATE SET k.type = 'card', k.status = 'active', k.opened_at = row.card_created_at
  MERGE (u)-[o:LINKED_ACCOUNT]->(k)
    ON CREATE SET o.link_type = 'owner', o.first_at = row.at
  MERGE (c)-[l:LINKED_ACCOUNT]->(k)
    ON CREATE SET l.link_type = 'card', l.first_at = row.at)
FOREACH (_ IN CASE WHEN row.payer IS NULL OR row.payee IS NULL THEN [] ELSE [1] END |
  MERGE (p:Account {account_id: row.payer})
    ON CREATE SET p.type = 'upi', p.status = 'active'
  MERGE (q:Account {account_id: row.payee})
    ON CREATE SET q.type = 'upi', q.status = 'active'
  MERGE (p)-[b:SAME_BENEFICIARY]->(q)
    ON CREATE SET b.first_at = row.at, b.transfer_count = 0
  SET b.transfer_count = b.transfer_count + coalesce(row.transfers, 1), b.last_at = CASE WHEN b.last_at > row.at THEN b.last_at ELSE row.at END)
