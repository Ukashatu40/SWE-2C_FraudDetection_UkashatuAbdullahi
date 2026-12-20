#!/usr/bin/env bash
# Benchmark the rule evaluator. Close other programs first: anything else that runs distorts the result.
set -euo pipefail
cd "$(dirname "$0")"
. ./java25.sh
cp=$(mktemp); trap 'rm -f "$cp"' EXIT
mvn -q -B -pl rules-core dependency:build-classpath -Dmdep.outputFile="$cp" 2>/dev/null
"$JAVA" -Drepo.root="$(cd ../.. && pwd)" -cp "rules-core/target/test-classes:rules-core/target/classes:$(cat "$cp")" org.openjdk.jmh.Main RuleEvaluatorBenchmark "$@"
