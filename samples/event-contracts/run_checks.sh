#!/usr/bin/env bash
# Run every contract check (Days 4 to 6) from the repository root.
# Needs: pip install grpcio-tools protobuf pyyaml googleapis-common-protos jsonschema openapi-spec-validator
# buf is optional (brew install bufbuild/buf/buf). The Mermaid check needs: npm install --no-save mermaid jsdom
set -euo pipefail
PROTO=api-specs/protobuf
DESC=$(mktemp -t events.XXXXXX.desc)

if command -v buf >/dev/null 2>&1; then
  echo "== buf lint =="; (cd "$PROTO" && buf lint) && echo "buf lint OK"
else
  echo "== buf not installed, skipping lint (brew install bufbuild/buf/buf) =="
fi

echo "== protoc compile =="
python -m grpc_tools.protoc -I "$PROTO" --include_imports --descriptor_set_out="$DESC" \
  $PROTO/fraud/*/v1/*.proto && echo "protoc OK"

echo "== topology sizing and config checks =="
python samples/kafka-sizing/kafka_sizing.py configs/kafka/topics.yaml configs/kafka/schema-compatibility.yaml | tail -2

echo "== schema to topic cross-check =="
python samples/event-contracts/check_schemas.py "$DESC" configs/kafka/topics.yaml

echo "== event model against topics and schemas =="
python samples/event-model/check_event_model.py configs/events/event-model.yaml configs/kafka/topics.yaml "$DESC"

echo "== sagas against the event model and policies =="
python samples/event-model/check_sagas.py configs/events/event-model.yaml configs/events/sagas.yaml configs/grpc/service-policies.yaml

echo "== CQRS read models and consistency register =="
python samples/event-model/check_read_models.py configs/events/event-model.yaml configs/kafka/topics.yaml configs/events/read-models.yaml

echo "== audit design against the event model and schemas =="
python -m grpc_tools.protoc -I api-specs/protobuf --include_imports --descriptor_set_out=/tmp/api.desc api-specs/protobuf/fraud/*/v1/*.proto
python samples/audit/check_audit_design.py configs/events/event-model.yaml configs/audit/audit-design.yaml /tmp/api.desc
echo "== audit chain demonstration =="
python samples/audit/hash_chain_demo.py

echo "== gRPC contracts, deadlines and gateway routes =="
python samples/api-contracts/check_grpc_contracts.py "$DESC" configs/grpc/service-policies.yaml configs/gateway/routes.yaml

echo "== OpenAPI against routes, policies and protos =="
python -W ignore samples/api-contracts/check_openapi.py "$DESC" api-specs/openapi/fraud-api.v1.yaml configs/gateway/routes.yaml configs/grpc/service-policies.yaml

echo "== round trip and decision checks =="
python samples/event-contracts/event_roundtrip.py | tail -2

if [ -d node_modules/mermaid ] && command -v node >/dev/null 2>&1; then
  echo "== Mermaid syntax of every diagram =="
  node samples/event-model/check_mermaid.mjs diagrams
else
  echo "== Mermaid check skipped (npm install --no-save mermaid jsdom to enable) =="
fi
echo "ALL CONTRACT CHECKS PASSED"