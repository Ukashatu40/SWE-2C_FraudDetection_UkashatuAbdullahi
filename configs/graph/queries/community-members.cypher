// The nodes of some communities. Only those with new accounts or known fraudsters are asked for, which are few.
CALL gds.graph.nodeProperty.stream($graph, 'community') YIELD nodeId, propertyValue
WITH nodeId, propertyValue AS community WHERE community IN $communities
RETURN community, collect(elementId(gds.util.asNode(nodeId))) AS members
