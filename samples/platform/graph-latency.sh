#!/usr/bin/env bash
# Measure lookups and updates on a large graph. Run after "mvn install", with nothing else running. Needs Docker with 7.5 GB of memory.
#   ./graph-latency.sh [cards]     default 1000000, about 25 minutes
set -euo pipefail
cd "$(dirname "$0")"
. ./run-main.sh
. ./neo4j/start.sh
root=$(cd ../.. && pwd)
report="$root/docs/08-graph/graph-latency.md"
measure() { run_main ml-evaluation com.shieldpay.fraud.evaluation.GraphLatency "$root/configs" "$bolt" "$password" "$1" "$2"; }
export GRAPH_HEAP=3G GRAPH_PAGES=2800M
volume=$(docker volume create)
start_neo4j $GRAPH_HEAP $GRAPH_PAGES "$volume"
clean() {
  docker stop -t 1 "$container" >/dev/null 2>&1 || true
  for _ in $(seq 30); do docker volume rm "$volume" >/dev/null 2>&1 && break; sleep 1; done # Docker needs a moment to release it
}
trap clean EXIT
measure "${1:-1000000}" load
# A clean stop writes everything to disk. Otherwise the first measurements would pay for the load.
docker stop -t 300 "$container" >/dev/null
start_neo4j $GRAPH_HEAP $GRAPH_PAGES "$volume"
trap clean EXIT # start_neo4j has set its own
size=$(docker exec "$container" du -sm /data/databases/neo4j | cut -f1)
measure "${1:-1000000}" "$report"
sed -i.bak "s/STORE_SIZE/$size MB/" "$report" && rm "$report.bak"
