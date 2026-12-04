#!/usr/bin/env bash
# Run every contract check (Days 4 and 5) from the repository root.
# Needs: pip install grpcio-tools protobuf pyyaml googleapis-common-protos jsonschema openapi-spec-validator
# buf is optional (brew install bufbuild/buf/buf).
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

echo "== gRPC contracts, deadlines and gateway routes =="
python samples/api-contracts/check_grpc_contracts.py "$DESC" configs/grpc/service-policies.yaml configs/gateway/routes.yaml

echo "== OpenAPI against routes, policies and protos =="
python -W ignore samples/api-contracts/check_openapi.py "$DESC" api-specs/openapi/fraud-api.v1.yaml configs/gateway/routes.yaml configs/grpc/service-policies.yaml

echo "== round trip and decision checks =="
python samples/event-contracts/event_roundtrip.py | tail -2
echo "ALL CONTRACT CHECKS PASSED"