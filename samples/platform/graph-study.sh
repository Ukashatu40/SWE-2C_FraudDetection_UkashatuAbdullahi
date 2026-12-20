#!/usr/bin/env bash
# Replay the synthetic month through a real Neo4j. Run after "mvn install". Needs Docker. Takes some minutes.
# Writes docs/08-graph/graph-study.md and data/out/graph-signals.bin, which decision-study.sh needs.
set -euo pipefail
cd "$(dirname "$0")"
. ./run-main.sh
. ./neo4j/start.sh
root=$(cd ../.. && pwd)
python="$root/.venv/bin/python"; [ -x "$python" ] || python=python3
if [ ! data/out/identities.bin -nt data/generate_dataset.py ]; then "$python" data/generate_dataset.py; fi
start_neo4j 2G 512M
run_main ml-evaluation com.shieldpay.fraud.evaluation.GraphReplay "$root/configs" data/out "$bolt" "$password" data/out/graph-signals.bin "$root/docs/08-graph/graph-study.md"
