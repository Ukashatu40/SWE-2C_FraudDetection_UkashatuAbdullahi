#!/usr/bin/env bash
# Measures how many requests one Redis can count (limits.lua, three limits per request, 1,000 clients).
# The load generator runs in the same container, so no network is involved. Run it with nothing else running.
set -euo pipefail
cd "$(dirname "$0")/../.."
name=$(docker run -d --rm -v "$PWD/samples/platform/gateway-guard/src/main/resources/limits.lua:/limits.lua:ro" redis:8)
trap 'docker rm -f "$name" >/dev/null' EXIT
until docker exec "$name" redis-cli ping 2>/dev/null | grep -q PONG; do sleep 0.1; done
sha=$(docker exec "$name" sh -c 'redis-cli script load "$(cat /limits.lua)"')
for clients in 10 50; do
  echo "== $clients connections"
  docker exec "$name" redis-benchmark -q --precision 2 -n 300000 -c "$clients" -r 1000 \
    evalsha "$sha" 4 gw:limit:client:submit:__rand_int__ gw:limit:endpoint:submit-transaction gw:limit:global gw:factor:client:submit:__rand_int__ 0 1 1000 1000 9000 1000 50000 1000 | tr '\r' '\n' | grep "requests per second" | tail -1
done
