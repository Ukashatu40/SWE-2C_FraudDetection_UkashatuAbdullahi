// Graph in memory for the nightly analysis. No merchants and no public nodes: they would join everybody into one community.
MATCH (a:Card|Customer|Account)-[r:SHARED_DEVICE|USED_IP|SHARED_ADDRESS|LINKED_ACCOUNT|SAME_BENEFICIARY|REGISTERED_PHONE|REGISTERED_EMAIL]->(b)
WHERE b:Account OR COUNT { MATCH (b)<--(p:Card|Customer|Account) RETURN p LIMIT $scan } <= $caps[labels(b)[0]]
WITH gds.graph.project($graph, a, b, {sourceNodeLabels: labels(a), targetNodeLabels: labels(b), relationshipType: type(r)}, {undirectedRelationshipTypes: ['*']}) AS g
RETURN g.nodeCount AS nodes, g.relationshipCount AS relationships
