#!/usr/bin/env bash
# Generate the synthetic data and run the backtest. Run from anywhere, after "mvn install".
set -euo pipefail
cd "$(dirname "$0")"
. ./java25.sh
root=$(cd ../.. && pwd)
python="$root/.venv/bin/python"; [ -x "$python" ] || python=python3
if [ ! data/out/labels.csv -nt data/generate_dataset.py ]; then "$python" data/generate_dataset.py; fi
cp=$(mktemp); trap 'rm -f "$cp"' EXIT
mvn -q -B -pl rule-simulation dependency:build-classpath -Dmdep.outputFile="$cp" 2>/dev/null
"$JAVA" -cp "rule-simulation/target/classes:$(cat "$cp")" com.shieldpay.fraud.simulation.BacktestMain "$root/configs" data/out "$root/docs/06-rules/backtest-report.md"
