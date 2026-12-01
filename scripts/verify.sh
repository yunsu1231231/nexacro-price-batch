#!/usr/bin/env bash
# Single verification loop: local DB -> clean build -> unit/integration tests -> frontend static checks -> secrets guard.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Java/jdk-17.0.12}"

step() { printf '\n==> %s\n' "$*"; }

step "1/4 local MySQL (3307)"
"$ROOT/database/localdb.sh" start
"$ROOT/database/localdb.sh" reset 100 >/dev/null

step "2/4 backend: clean build + unit/integration tests (real MySQL)"
# 'clean' matters: the IDE's Java language server may write stale classes into target/ (TS-03)
(cd "$ROOT/backend" && ./mvnw -q -B clean test)
grep -h "Tests run" "$ROOT"/backend/target/surefire-reports/*.txt

step "3/4 frontend: Nexacro source files are well-formed XML"
if compgen -G "$ROOT/frontend/**/*.xfdl" >/dev/null || [ -d "$ROOT/frontend" ]; then
  python "$ROOT/scripts/check_frontend.py" "$ROOT/frontend"
fi

step "4/4 secrets guard"
if git -C "$ROOT" ls-files | grep -iE 'license.*\.xml$|\.env$' ; then
  echo "license/env file is tracked by git"; exit 1
fi
echo "VERIFY OK"
