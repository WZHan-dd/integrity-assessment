#!/usr/bin/env bash
set -euo pipefail
umask 077
root="$(cd "$(dirname "$0")/.." && pwd)"
state="$root/.local"
mysql_bin=${INTEGRITY_MYSQL_BIN:-/opt/homebrew/opt/mysql@8.4/bin}
port=43306
mkdir -p "$state"
if [[ ! -f "$state/runtime.env" ]]; then
  root_password=$(openssl rand -hex 24)
  app_password=$(openssl rand -hex 24)
  writer=$(openssl rand -hex 32)
  reader=$(openssl rand -hex 32)
  {
    printf 'INTEGRITY_DB_URL=%s\n' "jdbc:mysql://127.0.0.1:$port/integrity_dev"
    printf 'INTEGRITY_DB_USER=integrity_app\nINTEGRITY_DB_PASSWORD=%s\n' "$app_password"
    printf 'INTEGRITY_LOCAL_WRITER=%s\nINTEGRITY_LOCAL_READER=%s\n' "$writer" "$reader"
  } > "$state/runtime.env"
  printf '[client]\nuser=root\npassword=%s\nsocket=%s/mysql.sock\n' "$root_password" "$state" > "$state/mysql-admin.cnf"
  {
    printf "ALTER USER 'root'@'localhost' IDENTIFIED BY '%s';\n" "$root_password"
    printf 'CREATE DATABASE IF NOT EXISTS integrity_dev CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;\n'
    printf "CREATE USER IF NOT EXISTS 'integrity_app'@'127.0.0.1' IDENTIFIED BY '%s';\n" "$app_password"
    printf "GRANT ALL ON integrity_dev.* TO 'integrity_app'@'127.0.0.1';\n"
  } > "$state/mysql-bootstrap.sql"
fi
if [[ ! -d "$state/mysql/mysql" ]]; then
  "$mysql_bin/mysqld" --no-defaults --initialize-insecure --datadir="$state/mysql" --log-error="$state/mysql-init.log"
fi
admin=("$mysql_bin/mysql" "--defaults-file=$state/mysql-admin.cnf")
if "${admin[@]}" -Nse 'SELECT 1' >/dev/null 2>&1; then
  printf 'MySQL 已运行于 127.0.0.1:%s\n' "$port"
  exit 0
fi
args=(--no-defaults "--datadir=$state/mysql" --bind-address=127.0.0.1 "--port=$port" --mysqlx=OFF --skip-name-resolve "--socket=$state/mysql.sock" "--pid-file=$state/mysql.pid" "--log-error=$state/mysql.log")
if [[ -f "$state/mysql-bootstrap.sql" ]]; then args+=("--init-file=$state/mysql-bootstrap.sql"); fi
"$mysql_bin/mysqld" "${args[@]}" --daemonize
"${admin[@]}" -Nse 'SELECT VERSION()'
if [[ -f "$state/mysql-bootstrap.sql" ]]; then rm "$state/mysql-bootstrap.sql"; fi
