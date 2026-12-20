#!/usr/bin/env bash
# Replay the holdout days through rules, model and decision code, with every strategy and every failure.
# Run after "mvn install" and train.sh. Writes docs/09-risk-scoring/decision-study.md.
set -euo pipefail
cd "$(dirname "$0")"
. ./run-main.sh
root=$(cd ../.. && pwd)
python="$root/.venv/bin/python"; [ -x "$python" ] || python=python3
if [ ! data/out/labels.csv -nt data/generate_dataset.py ]; then "$python" data/generate_dataset.py; fi
run_main ml-evaluation com.shieldpay.fraud.evaluation.DecisionStudy "$root/configs" data/out models "$root/docs/09-risk-scoring/decision-study.md"
