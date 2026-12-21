# Key management with Vault

Sources: pp.35, 40. Decision: [ADR-020](../adr/ADR-020-mesh-and-keys.md). All keys and rights: [key-register.md](key-register.md). Policies: [configs/vault](../../configs/vault).

## Where a key lives

| | Read into memory | Stays in Vault |
|---|---|---|
| Keys | hash of cards, hash of persons, own certificate | contact data, audit tokens, audit signature |
| Used | for every payment | rarely, or in batches |
| Vault is down | payments continue | the function waits |
| Service is taken over | the key is lost | the key can be used, not copied; access ends with the identity |

This is the main trade-off. Vault Transit for the card key would be safer, but at 3,000 payments per second Vault would become part of every payment, with its own failures and restarts.

## How a service gets its secrets

1. The pod has a service account. Its short token is only valid for Vault.
2. The Vault agent in the pod logs in with it. Vault asks Kubernetes whether the account is real and gives a token with the policy of this service, valid for 1 hour.
3. The agent writes the keys to a file system in memory. The application reads them from there. It needs no Vault library.
4. The agent renews certificate and database login before they expire.

A missing or short key stops the start of transaction-ingestion. An empty key must never become a hash.

## Operation

| Topic | Design |
|---|---|
| Servers | 5 with Raft storage in 3 zones, one Vault per cell |
| Start | sealed key in the cloud KMS, so a restart needs no person |
| Recovery key | 5 parts, 3 needed, with 5 people of different departments |
| Root token | destroyed after the set-up; a new one needs 3 parts |
| Log | every request goes to two log devices. Vault stops if it cannot write to any of them |
| Backup | snapshot every hour, encrypted, in the same jurisdiction |
| Vault is gone | running pods continue until the login expires (1 hour). New pods do not start. `VaultUnavailable` (P1) calls after 2 minutes |

## Who may do what

| Role | May | May not |
|---|---|---|
| Service | read or use its own keys | see others |
| Key custodian | rotate, see versions and dates | read, export, use |
| Rotation job | create a key document, add a version | read it, replace it |
| Platform engineer | operate the servers | read keys; a policy change needs a second person and goes through Git |

The rotation job has the right `patch` and not `update`. With `update` a mistake could replace the document and lose the old version, and with it the history of every card. A wrong `patch` can still damage one version, so Vault keeps the last 10 states of the document.

## Change of the card key

| Step | What happens | Way back |
|---|---|---|
| 1 | The job adds version 2. Version 1 stays the current one | remove version 2 |
| 2 | Ingestion restarts in waves. It names with version 1 and links the hash of version 2 | remove version 2 |
| 3 | When every pod knows version 2, the job makes it the current one, and ingestion restarts again | make version 1 the current one |
| 4 | 400 days. The share of payments that only the old key recognises falls to zero | as 3 |
| 5 | Version 1 is destroyed | none |

Steps 1 and 3 are separate for a reason. If version 2 were used at once, a new card that reaches an old and a new pod would get two names. A test runs the three kinds of pods against each other. One small gap is left: in step 3, a new card whose first two payments arrive within milliseconds at two kinds of pods.

If the key has leaked, 400 days are too long. Then the hashes in all stores are replaced at once, with the platform in maintenance for the affected cell. Runbook: [card key leaked](../12-observability/runbooks/card-key-leaked.md).

## Tests

[vault_test.py](../../samples/security/vault_test.py) starts a Vault in memory and loads the generated policies.

- 13 services x 35 paths = 455 combinations: each service has exactly the rights of the register.
- The life of the card key: create, add a version, read by ingestion, refused for the job, for custodians and for other services.
- Rotation of an audit key by a custodian, who cannot decrypt. Old data can still be read.

Not tested: login through Kubernetes, database logins, certificates, loss of servers.
