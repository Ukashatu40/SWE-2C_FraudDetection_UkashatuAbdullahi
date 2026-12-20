#!/usr/bin/env bash
# Builds the Neo4j image of the tests, the smoke test and the graph study. Docker keeps the layers, so a repeat takes a second.
set -euo pipefail
docker build -q -t swe2c-neo4j "$(dirname "$0")" >/dev/null
