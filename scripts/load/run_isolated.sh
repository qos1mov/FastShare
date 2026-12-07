#!/usr/bin/env bash
# Load test against an isolated backend on 127.0.0.1:8010 using the throwaway test PostgreSQL
# (127.0.0.1:55440) and Redis (127.0.0.1:56390). Never point this at the production server.
# Usage (from the repo root): scripts/load/run_isolated.sh [pairs] [transfers] [concurrency]
set -u
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
B=$ROOT/backend
P=$B/.venv/bin/python
PORT=8010
ss -ltn | grep -q ":$PORT " && { echo "port $PORT busy"; exit 1; }
pg_isready -q -h 127.0.0.1 -p 55440 || { echo 'test PostgreSQL 127.0.0.1:55440 is not running'; exit 1; }
redis-cli -p 56390 ping > /dev/null 2>&1 || { echo 'test Redis 127.0.0.1:56390 is not running'; exit 1; }
BLOBS=$(mktemp -d /tmp/fs-load-blobs.XXXXXX)
export FASTSHARE_PROFILE=dev FASTSHARE_DEBUG=false
export FASTSHARE_DATABASE_URL=postgresql+asyncpg://fastshare@127.0.0.1:55440/fastshare
export FASTSHARE_REDIS_URL=redis://127.0.0.1:56390/1
export FASTSHARE_BLOB_BACKEND=local FASTSHARE_BLOB_LOCAL_DIR=$BLOBS
# Limits are raised only for this throwaway instance so the measurement is not throttled.
export FASTSHARE_REGISTER_RATE_PER_IP_PER_MINUTE=100000 FASTSHARE_REGISTER_RATE_GLOBAL_PER_MINUTE=100000
export FASTSHARE_TRANSFER_RATE_PER_DEVICE_PER_MINUTE=100000 FASTSHARE_PAIRING_CLAIM_RATE_PER_DEVICE_PER_MINUTE=100000
cd "$B" || exit 1
$P -m alembic upgrade head > /dev/null || { echo 'alembic upgrade failed'; rm -rf "$BLOBS"; exit 1; }
$P -m uvicorn app.main:app --host 127.0.0.1 --port $PORT --log-level warning > /tmp/fs-load-server.log 2>&1 &
SRV=$!
trap 'kill $SRV 2>/dev/null; wait $SRV 2>/dev/null; rm -rf "$BLOBS"' EXIT
for i in $(seq 1 30); do curl -s -o /dev/null -w '%{http_code}' --max-time 2 http://127.0.0.1:$PORT/readyz | grep -q 200 && break; sleep 1; done
$P "$ROOT/scripts/load/load_test.py" http://127.0.0.1:$PORT "${1:-40}" "${2:-200}" "${3:-20}"
rc=$?
echo "server RSS: $(ps -o rss= -p $SRV | tr -d ' ') KB, server log errors: $(grep -cE 'Traceback|ERROR' /tmp/fs-load-server.log)"
exit $rc
