# Card key leaked

No alert starts this runbook. The head of security decides that the key which turns card numbers into hashes is no longer secret. Background: [Vault](../../10-security/vault.md), [encryption](../../10-security/encryption.md), [ADR-018](../../adr/ADR-018-card-data-boundary.md).

## What it means

With the key and a list of hashes, an attacker can try all card numbers of a known bank and find out which card belongs to which hash. Hashes are in Kafka, in every database, in the graph and in the audit chain. The numbers themselves are not there. Payments go on safely: the key does not allow anybody to pay.

## First hour

1. Take away all logins of the role that read the key: `vault lease revoke -prefix auth/kubernetes/login/transaction-ingestion`. Ingestion keeps the key in memory and goes on for at most one hour.
2. Find out who read the key, and when: log of Vault, path `secret/data/identity/card`.
3. Close the stores to everything except the services: no exports, no copies, no access by people.
4. Call security, compliance and the risk director. Compliance decides about the notices. The times are the same as for [CardDataFound](CardDataFound.md).

## Replace the key

The normal change takes 400 days, because old payments still use the old hash ([vault.md](../../10-security/vault.md)). After a leak that is too long. All hashes are replaced at once:

| Step | What happens | Way back |
|---|---|---|
| 1 | The cell goes into maintenance. The issuer decides with its stand-in limits | end the maintenance |
| 2 | The rotation job adds a new version of the key, and it becomes the current one at once | make the old version the current one |
| 3 | Redis is emptied. Windows fill again within 24 hours | none needed |
| 4 | Databases and graph: every hash is replaced through a table old to new. ShieldPay has no list of card numbers, so the table grows with the first payment of each card | keep the old column until step 6 |
| 5 | End of maintenance. Ingestion names with the new key and links the old hash for the known cards | step 2 |
| 6 | After 30 days: delete the old column and the table. The old version of the key is destroyed | none |

The audit chain is not changed, because that would break it. Its entries keep the old hashes. Access to it is limited to two named persons until the retention ends, and compliance records this.

**Open point:** step 4 depends on the next payment of a card. Until then its history is found only through the table, which itself has to be protected like the key. This procedure is written down and has not been tried out.

## Over when

No store except the audit chain contains an old hash, and the log of Vault shows only the reads of ingestion.
