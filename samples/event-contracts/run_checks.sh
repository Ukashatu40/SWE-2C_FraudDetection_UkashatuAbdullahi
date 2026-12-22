#!/usr/bin/env bash
# Run every contract and design check from the repository root.
#   bash samples/event-contracts/run_checks.sh        summary, full output of failures
#   bash samples/event-contracts/run_checks.sh -v     full output of every check
# Needs: pip install grpcio-tools protobuf pyyaml googleapis-common-protos jsonschema openapi-spec-validator
#        npm ci --prefix samples/event-model          (Mermaid check)
#        brew install bufbuild/buf/buf                (schema lint)
#        Docker                                       (Istio, Vault, Envoy, Prometheus and Alertmanager checks)
# A missing optional tool is reported as SKIPPED. With CI=true it is a failure.
#
# The schemas are compiled first because most checks read the descriptor. The remaining checks only
# read the repository, so they run at the same time. Each has its own log and its own exit code.
set -uo pipefail
cd "$(dirname "$0")/../.."

VERBOSE=0
[ "${1:-}" = "-v" ] && VERBOSE=1
export PYTHONDONTWRITEBYTECODE=1
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
DESC="$WORK/api.desc"
NAMES=()
PIDS=()

start() { # start <name> <command...>
  local name=$1 log="$WORK/${#NAMES[@]}.log"
  shift
  NAMES+=("$name")
  "$@" >"$log" 2>&1 &
  PIDS+=($!)
}

skip() { # skip <reason>: exit code 77 means skipped
  echo "$1"
  [ "${CI:-}" = "true" ] && return 1
  return 77
}

buf_lint() {
  command -v buf >/dev/null 2>&1 || { skip "buf is not installed"; return; }
  (cd api-specs/protobuf && buf lint) && echo "no lint findings"
}

mermaid() {
  [ -d samples/event-model/node_modules/mermaid ] || { skip "run: npm ci --prefix samples/event-model"; return; }
  node samples/event-model/check_mermaid.mjs diagrams docs
}

docker_runs() {
  docker info >/dev/null 2>&1
}

# analyze finds references that lead nowhere, validate finds wrong fields. Each has found something that the other did not.
istio_files() {
  docker_runs || { skip "Docker does not run"; return; }
  local tool=(docker run --rm -v "$PWD/configs:/c:ro" istio/istioctl:1.32.2)
  "${tool[@]}" analyze --use-kube=false /c/istio /c/kubernetes && "${tool[@]}" validate -f /c/istio && echo "istioctl: no findings"
}

kubernetes_files() {
  docker_runs || { skip "Docker does not run"; return; }
  python samples/delivery/validate.py
}

alert_rules() {
  docker_runs || { skip "Docker does not run"; return; }
  python samples/monitoring/rules_test.py
}

# The Collector reads its configurations; Fluent Bit runs the masks of the log standard and loads its configuration.
telemetry_files() {
  docker_runs || { skip "Docker does not run"; return; }
  local tier
  for tier in agent sampling laptop; do
    docker run --rm -v "$PWD/configs/otel:/c:ro" otel/opentelemetry-collector-contrib:0.167.0 validate --config=/c/$tier-collector.yaml || return 1
  done
  echo "Collector: three configurations valid"
  python samples/observability/logging_test.py
}

vault_policies() {
  docker_runs || { skip "Docker does not run"; return; }
  python samples/security/vault_test.py
}

# Envoy reads the whole configuration, the contracts and the certificates, and starts nothing.
envoy_config() {
  docker_runs || { skip "Docker does not run"; return; }
  local dir="$WORK/envoy"
  mkdir -p "$dir/tls" && cp configs/gateway/envoy.yaml configs/gateway/secret-*.yaml "$dir/" && cp "$DESC" "$dir/api.desc" || return 1
  openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=check -keyout "$dir/tls/tls.key" -out "$dir/tls/tls.crt" 2>/dev/null || return 1
  cp "$dir/tls/tls.crt" "$dir/tls/partners.pem"
  chmod -R a+rX "$WORK" && chmod a+r "$dir/tls/tls.key"
  docker run --rm -v "$dir:/etc/envoy:ro" envoyproxy/envoy:v1.40.2 envoy --mode validate -l warning -c /etc/envoy/envoy.yaml
}

# Regenerate into a copy and compare, so a check never changes the working tree.
board_deck() {
  [ -d samples/assembly/node_modules/pptxgenjs ] || { skip "run: npm ci --prefix samples/assembly"; return; }
  node samples/assembly/build_deck.cjs --check
}

generated_docs() {
  local copy="$WORK/copy" rc=0 dir gen
  mkdir -p "$copy"
  tar --exclude=node_modules --exclude=target --exclude=samples/platform/data/out -cf - configs docs diagrams api-specs samples | tar -xf - -C "$copy" || return 1
  for gen in samples/event-model/generate_*.py samples/audit/generate_*.py samples/rules/generate_*.py samples/ml/generate_*.py samples/graph/generate_*.py samples/security/generate_*.py samples/gateway/generate_*.py samples/monitoring/generate_*.py samples/observability/generate_*.py samples/api-contracts/build_openapi.py; do
    (cd "$copy" && python "$gen") || { echo "generator failed: $gen"; rc=1; }
  done
  for dir in configs docs diagrams api-specs; do
    diff -rq -x .DS_Store "$dir" "$copy/$dir" || rc=1
  done
  [ $rc -eq 0 ] && echo "generated files match their sources"
  return $rc
}

echo "== protoc compile =="
python -m grpc_tools.protoc -I api-specs/protobuf --include_imports --descriptor_set_out="$DESC" \
  api-specs/protobuf/fraud/*/v1/*.proto || { echo "FAILED: protoc. The other checks need its output."; exit 1; }
echo "protoc OK"

TOPICS=configs/kafka/topics.yaml
MODEL=configs/events/event-model.yaml
POLICIES=configs/grpc/service-policies.yaml
ROUTES=configs/gateway/routes.yaml

start "buf lint" buf_lint
start "topology sizing" python samples/kafka-sizing/kafka_sizing.py $TOPICS configs/kafka/schema-compatibility.yaml
start "schemas against topics" python samples/event-contracts/check_schemas.py "$DESC" $TOPICS
start "event model" python samples/event-model/check_event_model.py $MODEL $TOPICS "$DESC"
start "sagas" python samples/event-model/check_sagas.py $MODEL configs/events/sagas.yaml $POLICIES
start "read models" python samples/event-model/check_read_models.py $MODEL $TOPICS configs/events/read-models.yaml
start "audit design" python samples/audit/check_audit_design.py $MODEL configs/audit/audit-design.yaml "$DESC"
start "audit hash chain" python samples/audit/hash_chain_demo.py
start "Cosmos case demo" python samples/cases/cosmos_demo.py
start "Target case demo" python samples/cases/target_demo.py
start "rule catalogue" python samples/rules/check_rules.py "$DESC"
start "ML and fallbacks" python samples/ml/check_ml.py
start "graph design" python samples/graph/check_graph.py
start "security design" python samples/security/check_security.py
start "Istio files" istio_files
start "gateway design" python samples/gateway/check_gateway.py
start "Envoy configuration" envoy_config
start "monitoring design" python samples/monitoring/check_monitoring.py
start "alert rules" alert_rules
start "observability design" python samples/observability/check_observability.py
start "Collector and Fluent Bit" telemetry_files
start "Vault policies" vault_policies
start "delivery design" python samples/delivery/check_delivery.py
start "delivery files" python samples/delivery/generate_delivery.py --check
start "Kubernetes files" kubernetes_files
start "error budget gate" python samples/delivery/budget_gate_test.py
start "cost model" python samples/delivery/cost_model.py --check
start "gRPC contracts" python samples/api-contracts/check_grpc_contracts.py "$DESC" $POLICIES $ROUTES
start "OpenAPI" python -W ignore samples/api-contracts/check_openapi.py "$DESC" api-specs/openapi/fraud-api.v1.yaml $ROUTES $POLICIES
start "event round trip" python samples/event-contracts/event_roundtrip.py
start "Mermaid syntax" mermaid
start "C4 level 2" python samples/event-model/check_c4.py diagrams/c4/c4-l2-container.md $POLICIES $TOPICS
start "diagram exports" node samples/event-model/export_diagrams.mjs --check
start "generated docs" generated_docs
start "relative links" python samples/event-contracts/check_links.py
start "names across documents" python samples/assembly/check_consistency.py
start "Board presentation" board_deck
start "master document and submission" python samples/assembly/assemble.py --check

failed=0
skipped=0
for i in "${!NAMES[@]}"; do
  wait "${PIDS[$i]}"
  rc=$?
  log="$WORK/$i.log"
  case $rc in
    0) state=PASS ;;
    77) state=SKIPPED; skipped=$((skipped + 1)) ;;
    *) state="FAIL($rc)"; failed=$((failed + 1)) ;;
  esac
  printf '%-9s %-24s %s\n' "$state" "${NAMES[$i]}" "$(tail -1 "$log")"
  if [ $VERBOSE -eq 1 ] || { [ $rc -ne 0 ] && [ $rc -ne 77 ]; }; then
    sed 's/^/    /' "$log"
  fi
done

echo
if [ $failed -gt 0 ]; then
  echo "$failed of ${#NAMES[@]} CHECKS FAILED"
  exit 1
fi
echo "ALL CHECKS PASSED (${#NAMES[@]} checks, $skipped skipped)"
