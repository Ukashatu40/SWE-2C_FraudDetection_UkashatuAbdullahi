// GQ-07 Merchants with a similar name. Finds spelling variants of a blocked merchant.
CALL db.index.fulltext.queryNodes('merchant_name', $name) YIELD node, score
RETURN node.merchant_id AS merchant_id, node.name AS name, node.mcc AS mcc, round(score, 2) AS score
ORDER BY score DESC, merchant_id LIMIT $limit
