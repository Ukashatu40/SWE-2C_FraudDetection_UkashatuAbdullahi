// GQ-06 Accounts through which other people's money passes (betweenness): possible mules. Only transfers between accounts are used,
// and an account that only receives is a shop. Sampled, because the exact value needs a search from every node.
CALL gds.betweenness.stream($graph, {nodeLabels: ['Account'], relationshipTypes: ['SAME_BENEFICIARY'], concurrency: $concurrency, samplingSize: $sample, samplingSeed: 42}) YIELD nodeId, score
WITH gds.util.asNode(nodeId) AS n, score WHERE score > 0 AND EXISTS { (n)-[:SAME_BENEFICIARY]->() } AND EXISTS { (n)<-[:SAME_BENEFICIARY]-() }
RETURN labels(n)[0] AS type, n.account_id AS ref, round(score, 1) AS score
ORDER BY score DESC, ref LIMIT $limit
