# Neo4j 5.26 LTS with the Graph Data Science library, both pinned. Used by the tests, the smoke test and the graph study.
FROM neo4j:5.26.35-community
ADD --checksum=sha256:6b242e2d3f1fcf58f6f2f8186aa4b093a045d6b71a1a0f3451647988fcdf2abe --chown=neo4j:neo4j --chmod=644 https://graphdatascience.ninja/neo4j-graph-data-science-2.13.16.jar /var/lib/neo4j/plugins/graph-data-science.jar
ENV NEO4J_dbms_security_procedures_unrestricted=gds.* \
    NEO4J_dbms_usage__report_enabled=false
