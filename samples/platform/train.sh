#!/usr/bin/env bash
# Export the training data with the production feature code, then train the models in a container.
# Run after "mvn install". Writes models/ and docs/07-ml/model-report.md. Needs Docker.
set -euo pipefail
cd "$(dirname "$0")"
. ./run-main.sh
root=$(cd ../.. && pwd)
python="$root/.venv/bin/python"; [ -x "$python" ] || python=python3
if [ ! data/out/labels.csv -nt data/generate_dataset.py ]; then "$python" data/generate_dataset.py; fi
run_main ml-evaluation com.shieldpay.fraud.evaluation.ExportTrainingData "$root/configs" data/out data/out/features.csv
docker build -q -t swe2c-training training > /dev/null
docker run --rm --network none -v "$root:/work" -w /work/samples/platform swe2c-training python training/train.py
