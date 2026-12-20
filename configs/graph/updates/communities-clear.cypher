// Removes last night's result before the new one is written, in the same transaction.
MATCH (n) WHERE n.community_id IS NOT NULL OR n.centrality_rank IS NOT NULL
REMOVE n.community_id, n.community_suspicion, n.centrality_rank
