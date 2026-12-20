// GQ-02 Shortest path from a card to a confirmed fraudster, up to 6 steps, for analysts.
// Merchants and public nodes are not followed: almost every card shares a supermarket with a fraudster.
MATCH (c:Card {card_hash: $card})
MATCH p = shortestPath((c)-[:SHARED_DEVICE|USED_IP|SHARED_ADDRESS|LINKED_ACCOUNT|SAME_BENEFICIARY|REGISTERED_PHONE|REGISTERED_EMAIL*1..6]-(f {fraud_label: 'confirmed'}))
WHERE none(n IN nodes(p)[1..] WHERE n:Merchant OR NOT n:Card AND NOT n:Customer AND NOT n:Account AND COUNT { MATCH (n)<--(person:Card|Customer|Account) RETURN person LIMIT $scan } > $caps[labels(n)[0]])
RETURN length(p) AS hops, [n IN nodes(p) | labels(n)[0]] AS via, [r IN relationships(p) | type(r)] AS relationships
ORDER BY hops LIMIT 1
