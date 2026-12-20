// GQ-03 Devices, addresses, phones and IP addresses that gained more than $threshold new connections since $since (account farming).
MATCH (n:Device|IPAddress|PhysicalAddress|PhoneNumber|Email)<-[r:SHARED_DEVICE|USED_IP|SHARED_ADDRESS|REGISTERED_PHONE|REGISTERED_EMAIL]-(o:Card|Customer)
WITH n, o, min(coalesce(r.first_shared_at, r.first_at, r.registration_date)) AS first
WITH n, count(CASE WHEN first >= $since THEN 1 END) AS new_connections, count(*) AS connections
WHERE new_connections > $threshold
RETURN labels(n)[0] AS type, coalesce(n.device_fingerprint, n.ip_hash, n.address_hash, n.phone_hash, n.email_hash) AS ref, new_connections, connections
ORDER BY new_connections DESC, ref LIMIT $limit
