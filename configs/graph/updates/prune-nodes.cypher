// Nodes that lost their last edge. Labelled ones stay: a known device of a fraudster must be recognised when it comes back.
MATCH (n:Device|IPAddress|PhysicalAddress|PhoneNumber|Email|Merchant|Card) WHERE NOT (n)--() AND n.fraud_label IS NULL
WITH n LIMIT $batch
DELETE n
RETURN count(*) AS deleted
