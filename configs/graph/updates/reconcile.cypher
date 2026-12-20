// GM-02 Which transactions of the ledger are missing in the graph, completely or in part.
UNWIND range(0, size($rows) - 1) AS i
WITH i, $rows[i] AS row
OPTIONAL MATCH (c:Card {card_hash: row.card})
WITH i, row, c,
     EXISTS { (c)-[t:TRANSACTED_WITH]->(:Merchant {merchant_id: row.merchant}) WHERE t.timestamp >= row.at } AS payment,
     row.device IS NULL OR EXISTS { (c)-[r:SHARED_DEVICE]->(:Device {device_fingerprint: row.device}) WHERE r.last_shared_at >= row.at } AS device,
     row.ip IS NULL OR EXISTS { (c)-[r:USED_IP]->(:IPAddress {ip_hash: row.ip}) WHERE r.timestamp >= row.at } AS ip,
     row.address IS NULL OR EXISTS { (c)-[r:SHARED_ADDRESS]->(:PhysicalAddress {address_hash: row.address}) WHERE r.last_at >= row.at } AS address,
     row.payer IS NULL OR row.payee IS NULL OR EXISTS { (:Account {account_id: row.payer})-[r:SAME_BENEFICIARY]->(:Account {account_id: row.payee}) WHERE r.last_at >= row.at } AS transfer
WHERE NOT (payment AND device AND ip AND address AND transfer)
RETURN i, payment, transfer
