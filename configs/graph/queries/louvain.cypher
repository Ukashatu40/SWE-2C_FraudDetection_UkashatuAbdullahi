// Louvain puts every node of the projected graph into a community. Modularity tells how clear the division is.
CALL gds.louvain.mutate($graph, {mutateProperty: 'community', concurrency: $concurrency}) YIELD modularity
RETURN modularity
