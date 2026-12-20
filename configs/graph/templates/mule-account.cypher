// GT-03 Money mule: an account gets money from several new payers and passes it on, all within a day.
MATCH (m:Account) WHERE m.account_id IN [$payer, $payee]
WITH m, COUNT { (p:Account)-[r:SAME_BENEFICIARY]->(m) WHERE r.first_at >= $day_since } AS payers,
     COUNT { (m)-[r:SAME_BENEFICIARY]->(:Account) WHERE r.last_at >= $day_since } AS onward
WHERE payers >= $mule_payers AND (onward >= 1 OR m.account_id = $payer)
RETURN 'GT-03' AS template, payers AS size
