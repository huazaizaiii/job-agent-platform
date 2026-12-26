#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
bash scripts/enterprise-mysql.sh --init-only
unset ENTERPRISE_MYSQL_PASSWORD ENTERPRISE_MYSQL_PORT
mkdir -p .local/docker-agent services/api/data
if [[ $# == 0 ]]; then set -- up -d --build --wait; fi
exec docker compose -p jobspace-enterprise --env-file .local/enterprise-mysql.env -f compose.yaml "$@"
