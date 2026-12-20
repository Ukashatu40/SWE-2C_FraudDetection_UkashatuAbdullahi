// GQ-04 Communities, after Louvain. Conductance: share of the connections of a community that lead out of it.
// Both lists are joined by grouping. Looking up each community in the other list would be quadratic.
CALL () {
  CALL gds.graph.nodeProperty.stream($graph, 'community') YIELD nodeId, propertyValue
  WITH propertyValue AS community, gds.util.asNode(nodeId) AS n
  WITH community, min(coalesce(n.card_hash, n.customer_hash, n.account_id)) AS name,
       count(CASE WHEN n:Customer THEN 1 END) AS customers, count(CASE WHEN n:Account THEN 1 END) AS accounts,
       count(CASE WHEN n:Account AND n.opened_at >= $young_since THEN 1 END) AS young,
       count(CASE WHEN n:Customer AND n.fraud_label = 'confirmed' THEN 1 END) AS confirmed_customers,
       count(CASE WHEN n.fraud_label = 'confirmed' THEN 1 END) AS confirmed
  WHERE customers >= $customers
  RETURN community, {name: name, customers: customers, accounts: accounts, young: young, confirmed_customers: confirmed_customers, confirmed: confirmed} AS g, null AS conductance
  UNION ALL
  CALL gds.conductance.stream($graph, {communityProperty: 'community', concurrency: $concurrency}) YIELD community, conductance
  RETURN community, null AS g, conductance
}
WITH community, collect(g)[0] AS g, max(conductance) AS conductance
WHERE g IS NOT NULL
RETURN community, g.name AS name, g.customers AS customers, g.accounts AS accounts, g.young AS young, g.confirmed_customers AS confirmed_customers, g.confirmed AS confirmed, conductance
ORDER BY name
