#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
mkdir -p .local
config=.local/enterprise-mysql.env
if [[ ! -f "$config" ]]; then
  port="${ENTERPRISE_MYSQL_PORT:-13316}"
  [[ "$port" =~ ^[0-9]{1,5}$ ]] && ((port > 0 && port < 65536)) || { echo "Invalid MySQL port"; exit 1; }
  (set -C
    printf 'ENTERPRISE_MYSQL_PORT=%s\nENTERPRISE_MYSQL_PASSWORD=%s\n' "$port" "$(openssl rand -hex 24)" > "$config")
fi
if [[ ! -f .local/enterprise-mysql.root ]]; then (set -C; openssl rand -hex 32 > .local/enterprise-mysql.root); fi
if [[ "${1:-}" == --init-only ]]; then exit 0; fi
unset ENTERPRISE_MYSQL_PASSWORD ENTERPRISE_MYSQL_PORT
docker compose -p jobspace-enterprise --env-file "$config" -f compose.enterprise.yaml up -d --wait mysql
