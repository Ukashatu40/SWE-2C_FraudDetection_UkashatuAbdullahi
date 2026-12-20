# Model registry and deployment pipeline

Source: p.33. Diagram: [pipeline](../../diagrams/ml/pipeline.md).

## What an entry contains

[model.schema.json](../../configs/ml/model.schema.json) defines it, and `check_ml.py` checks every entry.

| Field of the brief | Field in the entry |
|---|---|
| Model type | `models.*.type` |
| Training date | `training.trained_on` |
| Dataset size | `training.rows`, `training.fraud_rows` |
| Validation metrics | `validation`, with the basis of the figures |
| Approver | `approval.approver`, `approved_on` |
| Deployment date | `approval.deployed_on` |

[ENH] Added because they answer questions after an incident:

| Field | Question it answers |
|---|---|
| `training.data_sha256`, `config_fingerprint` | With which data and settings was it trained? |
| `models.*.sha256` | Is the running file the one that was approved? The service refuses any other |
| `features`, `defaults` | Which inputs does it expect, and what replaces a lost one? |
| `reference` | What did inputs and scores look like? The drift monitor needs it |
| `change` | Why does this version exist? |

## Product

| Option | Assessment |
|---|---|
| MLflow (chosen for production) | known to ML teams, open source, stores metadata in PostgreSQL and files in object storage, which the platform already has. Roles are aliases such as `champion` |
| Own service | more work, no benefit |
| Files in Git (used in the sample) | enough to show the process: [models/](../../samples/platform/models/) holds the same content that MLflow would store as an artefact |

MLflow holds the models. [deployment.yaml](../../configs/ml/deployment.yaml) says which version has which role, and changes by pull request. The audit trail therefore has an author, a reviewer and a time for each deployment.

## Pipeline

| Step | What happens | Goes on when | Event |
|---|---|---|---|
| 1 Train | export with production code, split by time, train, calibrate | conversion gives the same answers | model_registered |
| 2 Validate | holdout days that were not used before, per pattern, against baseline and champion | not worse than the champion | model_validated |
| 3 Pre-production | same image and configuration, replay of one day, load test | p99 at most 8 ms, examples match | - |
| 4 Shadow | challenger on all traffic, at least 7 days | criteria in [champion-challenger.md](champion-challenger.md) | challenger_deployed |
| 5 Approval | risk-director, not the author | signed in the registry | model_promotion_approved |
| 6 Canary | decides for 5% of the cards, at least 3 days | no stop condition | model_promoted_to_canary |
| 7 Full | decides for all cards; the old version stays loaded for 7 days | | model_promoted_to_champion |

Shadow comes before the canary. The brief lists both, and this order means that a model has seen real traffic before it decides anything.

`require_approval` in deployment.yaml is false in this demonstration, because nobody has approved these models. With `true` the service does not start with a champion or canary without an approver.

## Run it

`samples/platform/train.sh` does steps 1 and 2 in a container with fixed versions and without network. It writes the packages and the [model report](model-report.md).
