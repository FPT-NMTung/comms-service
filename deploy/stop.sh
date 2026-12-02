#!/usr/bin/env bash
# Stops comms-service started by start.sh. Succeeds when it is already stopped, so restart.sh can chain it.
set -euo pipefail

APP_NAME="comms-service"
APP_DIR="$(cd "$(dirname "$0")" && pwd)"
PID_FILE="$APP_DIR/app.pid"

if [ ! -f "$PID_FILE" ]; then
  echo "$APP_NAME is not running (no PID file)"
  exit 0
fi

# A zombie (exited, not yet reaped by its parent) counts as stopped.
alive() { ps -p "$1" -o stat= 2>/dev/null | grep -qv '^Z'; }

PID=$(cat "$PID_FILE")
if ! alive "$PID"; then
  echo "Process $PID not found, removing stale PID file"
  rm -f "$PID_FILE"
  exit 0
fi

echo "Stopping $APP_NAME (PID=$PID)..."
kill "$PID"

# Graceful shutdown lets in-flight requests finish for up to 30s (Spring default).
for _ in $(seq 1 40); do
  if ! alive "$PID"; then
    rm -f "$PID_FILE"
    echo "Stopped"
    exit 0
  fi
  sleep 1
done

echo "Still running after 40s, force kill"
kill -9 "$PID" 2>/dev/null || true
rm -f "$PID_FILE"
echo "Killed"
