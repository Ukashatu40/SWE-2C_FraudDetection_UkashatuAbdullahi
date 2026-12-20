#!/usr/bin/env bash
# Generate the synthetic data and run the backtest. Run from anywhere, after "mvn install".
set -euo pipefail
cd "$(dirname "$0")"
. ./run-main.sh
root=$(cd ../.. && pwd)
python="$root/.venv/bin/python"; [ -x "$python" ] || python=python3
if [ ! data/out/labels.csv -nt data/generate_dataset.py ]; then "$python" data/generate_dataset.py; fi
run_main rule-simulation com.shieldpay.fraud.simulation.BacktestMain "$root/configs" data/out "$root/docs/06-rules/backtest-report.md"
