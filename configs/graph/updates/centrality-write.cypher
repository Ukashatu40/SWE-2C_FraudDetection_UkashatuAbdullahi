UNWIND $rows AS row
MATCH (n) WHERE elementId(n) = row.id
SET n.centrality_rank = row.rank
