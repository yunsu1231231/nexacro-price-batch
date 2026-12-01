#!/usr/bin/env bash
# Project-local MySQL 8 instance (does NOT touch the system MySQL80 service).
# Usage: ./database/localdb.sh init|start|stop|status|reset|sql
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MYSQL_BIN="${MYSQL_BIN:-/c/Program Files/MySQL/MySQL Server 8.0/bin}"
PORT="${LOCALDB_PORT:-3307}"
# mysqld is unreliable with non-ASCII paths, so the data dir lives under LOCALAPPDATA by default.
DATA_ROOT="${LOCALDB_DIR:-${LOCALAPPDATA:-$HOME/AppData/Local}/erp-price-localdb}"
DATA_ROOT="$(cygpath -u "$DATA_ROOT" 2>/dev/null || echo "$DATA_ROOT")"
DATADIR="$DATA_ROOT/data"
LOG="$DATA_ROOT/mysqld.log"
APP_USER=price_app
APP_DB=price_db

w() { cygpath -w "$1" 2>/dev/null || echo "$1"; }
mysql_root() { "$MYSQL_BIN/mysql.exe" --default-character-set=utf8mb4 -h127.0.0.1 -P"$PORT" -uroot "$@"; }
is_up() { "$MYSQL_BIN/mysqladmin.exe" -h127.0.0.1 -P"$PORT" -uroot ping >/dev/null 2>&1; }

cmd_init() {
  if [ -d "$DATADIR" ]; then echo "already initialized: $DATADIR"; return; fi
  mkdir -p "$DATA_ROOT"
  "$MYSQL_BIN/mysqld.exe" --no-defaults --initialize-insecure --datadir="$(w "$DATADIR")" --log-error="$(w "$LOG")"
  echo "initialized $DATADIR"
}

cmd_start() {
  [ -d "$DATADIR" ] || cmd_init
  if is_up; then echo "localdb already running on $PORT"; return; fi
  nohup "$MYSQL_BIN/mysqld.exe" --no-defaults --datadir="$(w "$DATADIR")" --port="$PORT" \
    --bind-address=127.0.0.1 --mysqlx=OFF --log-error="$(w "$LOG")" \
    --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci \
    --default-time-zone=+09:00 --max-connections=200 >/dev/null 2>&1 &
  for _ in $(seq 1 60); do is_up && break; sleep 1; done
  is_up || { echo "localdb failed to start, see $LOG"; tail -20 "$LOG"; exit 1; }
  mysql_root -e "CREATE DATABASE IF NOT EXISTS $APP_DB DEFAULT CHARACTER SET utf8mb4;
    CREATE USER IF NOT EXISTS '$APP_USER'@'127.0.0.1' IDENTIFIED BY 'price_app_local';
    CREATE USER IF NOT EXISTS '$APP_USER'@'localhost' IDENTIFIED BY 'price_app_local';
    GRANT ALL ON $APP_DB.* TO '$APP_USER'@'127.0.0.1';
    GRANT ALL ON $APP_DB.* TO '$APP_USER'@'localhost';"
  echo "localdb running on 127.0.0.1:$PORT (db=$APP_DB user=$APP_USER)"
}

cmd_stop() { is_up && "$MYSQL_BIN/mysqladmin.exe" -h127.0.0.1 -P"$PORT" -uroot shutdown && echo stopped || echo "not running"; }
cmd_status() { is_up && echo "running on $PORT" || { echo "stopped"; exit 1; }; }
cmd_reset() {
  mysql_root "$APP_DB" < "$ROOT/database/schema.sql"
  mysql_root "$APP_DB" -e "CALL seed_products(${1:-1000});"
  echo "schema reset + seeded ${1:-1000} rows"
}
cmd_sql() { mysql_root "$APP_DB" "$@"; }

case "${1:-status}" in
  init) cmd_init ;; start) cmd_start ;; stop) cmd_stop ;; status) cmd_status ;;
  reset) shift; cmd_reset "$@" ;; sql) shift; cmd_sql "$@" ;;
  *) echo "usage: $0 init|start|stop|status|reset [n]|sql"; exit 2 ;;
esac
