# Sourced by the graph scripts.
# start_neo4j <heap> <page cache> [volume] starts a database that stops with the script. Without a volume it is empty and its data is
# thrown away. Sets $container, $bolt and $password.
password=$(LC_ALL=C tr -dc 'a-z0-9' </dev/urandom | head -c 20 || true)
start_neo4j() {
  ./neo4j/build.sh
  container=$(docker run -d --rm -p 127.0.0.1::7687 ${3:+-v "$3:/data"} -e NEO4J_AUTH="neo4j/$password" -e NEO4J_server_memory_heap_initial__size="$1" -e NEO4J_server_memory_heap_max__size="$1" -e NEO4J_server_memory_pagecache_size="$2" swe2c-neo4j)
  trap 'docker stop -t 1 "$container" >/dev/null 2>&1 || true' EXIT
  until docker logs "$container" 2>&1 | grep -q "Started\."; do sleep 0.5; done
  bolt="bolt://$(docker port "$container" 7687)"
}
