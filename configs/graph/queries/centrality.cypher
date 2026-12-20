// GQ-05 PageRank of shared infrastructure. Rank 1 connects the most, and the best connected, cards and customers.
CALL gds.pageRank.stream($graph, {concurrency: $concurrency}) YIELD nodeId, score
WITH gds.util.asNode(nodeId) AS n, score WHERE n:Device OR n:IPAddress OR n:PhysicalAddress OR n:PhoneNumber OR n:Email OR n:Account
RETURN elementId(n) AS id, labels(n)[0] AS type, coalesce(n.device_fingerprint, n.ip_hash, n.address_hash, n.phone_hash, n.email_hash, n.account_id) AS ref, round(score, 3) AS score
ORDER BY score DESC, ref LIMIT $limit
