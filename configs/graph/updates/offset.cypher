// Locks the position of one Kafka partition and returns the next expected offset.
MERGE (o:ConsumerOffset {id: $id}) ON CREATE SET o.next = 0
SET o.touched = datetime()
RETURN o.next AS next
