#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd "$(dirname "$0")/.." && pwd)"
cd "$project_dir"
mkdir -p .local/logs
export WEB_PORT="${WEB_PORT:-5173}"
for command_name in node npm java curl; do
  command -v "$command_name" >/dev/null 2>&1 || { echo "Missing command: $command_name" >&2; exit 1; }
done
python_bin="${PYTHON_BIN:-python3}"
if ! "$python_bin" -c 'import sys; assert sys.version_info >= (3, 11)' 2>/dev/null; then
  runtime_python="$HOME/.cache/codex-runtimes/codex-primary-runtime/dependencies/python/bin/python3"
  if [ -z "${PYTHON_BIN:-}" ] && [ -x "$runtime_python" ]; then
    python_bin="$runtime_python"
  else
    echo "Python 3.11+ required; set PYTHON_BIN to its executable path." >&2
    exit 1
  fi
fi
"$python_bin" -c 'import os,socket; sockets=[]
for port in (int(os.environ["WEB_PORT"]),8080,8001):
 s=socket.socket(); s.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1); s.bind(("127.0.0.1",port)); sockets.append(s)'
if [ "${1:-}" != "--built" ]; then
  if [ ! -x services/agent/.venv/bin/python ]; then
    "$python_bin" -m venv services/agent/.venv
  fi
  services/agent/.venv/bin/python -m pip install -r services/agent/requirements.lock.txt
  services/agent/.venv/bin/python -m pip install --no-deps -e services/agent
  if [ "$(uname)" = "Darwin" ] && [ ! -x .local/salary-ocr ] && command -v clang >/dev/null 2>&1; then
    clang -fobjc-arc -framework Foundation -framework Vision -framework ImageIO scripts/salary_ocr.m -o .local/salary-ocr
  fi
  (cd apps/web && npm ci --no-audit --no-fund)
  (cd services/browser && npm ci --ignore-scripts --no-audit --no-fund)
  (cd services/boss-mcp && npm ci --ignore-scripts --no-audit --no-fund)
  (cd services/api && bash ../../scripts/mvn.sh -B -ntp package -DskipTests)
elif [ ! -x services/agent/.venv/bin/python ] || [ ! -f services/api/target/job-api-0.1.0.jar ] || [ ! -f apps/web/node_modules/vite/bin/vite.js ]; then
  echo "Missing build. Run bash scripts/dev.sh first." >&2
  exit 1
fi
process_ids=()
cleanup() { for process_id in "${process_ids[@]}"; do kill "$process_id" 2>/dev/null || true; done; }
trap cleanup EXIT
trap 'exit 130' INT TERM
(cd services/agent && exec .venv/bin/python -m uvicorn job_agent.main:app --host 127.0.0.1 --port 8001) >.local/logs/agent.log 2>&1 &
process_ids+=("$!")
(
  if [[ -z "${ENTERPRISE_MYSQL_URL:-}" && -f .local/enterprise-mysql.env ]]; then
    port=$(sed -n 's/^ENTERPRISE_MYSQL_PORT=//p' .local/enterprise-mysql.env)
    ENTERPRISE_MYSQL_PASSWORD=$(sed -n 's/^ENTERPRISE_MYSQL_PASSWORD=//p' .local/enterprise-mysql.env)
    export ENTERPRISE_MYSQL_PASSWORD ENTERPRISE_MYSQL_USER=jobspace
    export ENTERPRISE_MYSQL_URL="jdbc:mysql://127.0.0.1:$port/jobspace_enterprise?sslMode=REQUIRED&connectTimeout=3000&socketTimeout=15000"
  fi
  cd services/api && exec java -jar target/job-api-0.1.0.jar
) >.local/logs/api.log 2>&1 &
process_ids+=("$!")
(cd apps/web && exec node node_modules/vite/bin/vite.js --port "$WEB_PORT" --host 127.0.0.1) >.local/logs/web.log 2>&1 &
process_ids+=("$!")
services/agent/.venv/bin/python -c 'import os,time,urllib.request
for attempt in range(60):
 try:
  [urllib.request.urlopen(url,timeout=1).close() for url in ("http://127.0.0.1:8001/health","http://127.0.0.1:"+os.environ["WEB_PORT"]+"/api/health")]
  break
 except Exception:
  time.sleep(1)
else:
 raise SystemExit("Startup failed: check .local/logs")'
echo "Ready: http://127.0.0.1:$WEB_PORT | Logs: .local/logs | Ctrl+C to stop"
while true; do
  for process_id in "${process_ids[@]}"; do
    kill -0 "$process_id" 2>/dev/null || { echo "A service stopped; check .local/logs" >&2; exit 1; }
  done
  sleep 2
done
