#!/usr/bin/env bash
# Follow-up experiment (ADR-005): Connector/J useLocalSessionState off vs on, same scenarios, back to back.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BASE='jdbc:mysql://127.0.0.1:3307/price_db?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8&connectionTimeZone=Asia/Seoul'
SC="${1:-S3,S4}"
# keep the PC awake for the duration (attempt 1 was invalidated by standby, see results/exp-localsession-attempt1)
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$(cygpath -w "$ROOT/scripts/keepawake.ps1")" -Minutes 90 &
AWAKE_PID=$!
trap 'kill $AWAKE_PID 2>/dev/null || true' EXIT
for flag in false true false true; do
  DB_URL="$BASE&useLocalSessionState=$flag" BENCH_OUT="results/exp-localsession-$flag.csv" \
    "$ROOT/benchmark/run.sh" --scenarios "$SC" --warmup 5 --runs 15 --seed "$RANDOM"
done
