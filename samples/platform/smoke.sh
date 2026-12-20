#!/usr/bin/env bash
# Start Redis, feature-store and rule-engine, and check them together. Run after "mvn install". Needs Docker.
set -euo pipefail
cd "$(dirname "$0")"
. ./java25.sh
root=$(cd ../.. && pwd)
python="$root/.venv/bin/python"; [ -x "$python" ] || python=python3
JAVA="$JAVA" "$python" smoke_test.py "$@"
