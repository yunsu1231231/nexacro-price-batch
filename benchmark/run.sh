#!/usr/bin/env bash
# Reproducible server-only benchmark: build -> start server (bench profile) -> run -> aggregate -> stop.
# Usage: ./benchmark/run.sh [extra bench.py args, e.g. --warmup 5 --runs 30 --scenarios S1,S2]
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Java/jdk-17.0.12}"
PORT="${BENCH_PORT:-8080}"

"$ROOT/database/localdb.sh" start
(cd "$ROOT/backend" && ./mvnw -q -B -DskipTests clean package)
JAR=$(ls "$ROOT"/backend/target/price-batch-*.jar | head -1)

"$JAVA_HOME/bin/java" -Xms512m -Xmx512m -jar "$JAR" --spring.profiles.active=bench --server.port="$PORT" \
  > "$ROOT/benchmark/server-bench.log" 2>&1 &
SERVER_PID=$!
trap 'kill $SERVER_PID 2>/dev/null || true' EXIT
for _ in $(seq 1 60); do
  curl -s -o /dev/null -X POST "http://127.0.0.1:$PORT/api/products/search?limit=1" && break; sleep 1
done

cd "$ROOT/benchmark"
OUT="${BENCH_OUT:-results/raw-results-server.csv}"
python -u bench.py --base "http://127.0.0.1:$PORT" --out "$OUT" "$@"
python aggregate.py "$OUT" "${OUT%.csv}-summary.csv" "${OUT%.csv}-summary.md"
