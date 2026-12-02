#!/usr/bin/env bash
# Starts comms-service in the background. Settings come from .env next to this script (see .env.example).
set -euo pipefail

APP_NAME="comms-service"
APP_DIR="$(cd "$(dirname "$0")" && pwd)"
PID_FILE="$APP_DIR/app.pid"

if [ -f "$APP_DIR/.env" ]; then
  set -a
  # .env is often edited on Windows; drop CRLF so values don't end in \r.
  . <(tr -d '\r' < "$APP_DIR/.env")
  set +a
fi

JAR="${JAR:-$APP_DIR/comms-service-0.0.1-SNAPSHOT.jar}"
JAVA_OPTS="${JAVA_OPTS:--Xms256m -Xmx512m}"
LOG_DIR="${LOG_DIR:-$APP_DIR/logs}"
PORT="${PORT:-8080}"
export PORT

for v in DB_URL DB_USERNAME DB_PASSWORD; do
  if [ -z "${!v:-}" ]; then
    echo "Missing $v (set it in $APP_DIR/.env)"
    exit 1
  fi
done
if [ ! -f "$JAR" ]; then
  echo "Jar not found: $JAR"
  exit 1
fi

if [ -f "$PID_FILE" ]; then
  PID=$(cat "$PID_FILE")
  if ps -p "$PID" -o args= 2>/dev/null | grep -q -- "$JAR"; then
    echo "$APP_NAME is already running (PID=$PID)"
    exit 1
  fi
  echo "Removing stale PID file"
  rm -f "$PID_FILE"
fi

mkdir -p "$LOG_DIR"
cd "$APP_DIR"

echo "Starting $APP_NAME on port $PORT..."
# Spring writes a rolling log file (10 MB x 7 files); stderr only catches JVM-level failures.
# shellcheck disable=SC2086
nohup java $JAVA_OPTS -Dlogging.file.name="$LOG_DIR/$APP_NAME.log" -jar "$JAR" \
  > /dev/null 2>> "$LOG_DIR/stderr.log" &
PID=$!
echo "$PID" > "$PID_FILE"

for _ in $(seq 1 60); do
  if ! ps -p "$PID" -o stat= 2>/dev/null | grep -qv '^Z'; then
    echo "Failed to start $APP_NAME, see $LOG_DIR/$APP_NAME.log and $LOG_DIR/stderr.log"
    rm -f "$PID_FILE"
    exit 1
  fi
  if curl -fs "http://127.0.0.1:$PORT/actuator/health" > /dev/null 2>&1; then
    echo "$APP_NAME started (PID=$PID), health UP"
    exit 0
  fi
  sleep 1
done

echo "$APP_NAME is running (PID=$PID) but health is not UP after 60s, see $LOG_DIR/$APP_NAME.log"
exit 1
