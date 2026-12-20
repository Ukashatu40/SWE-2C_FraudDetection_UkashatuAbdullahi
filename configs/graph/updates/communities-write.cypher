UNWIND $rows AS row
MATCH (n) WHERE elementId(n) IN row.members
SET n.community_id = row.id, n.community_suspicion = row.suspicion
