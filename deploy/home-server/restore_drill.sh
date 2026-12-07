#!/usr/bin/env bash
# Restore the newest backup into a throwaway PostgreSQL on 127.0.0.1:55460 and compare row counts
# with the live database (read-only queries). The throwaway cluster is removed afterwards.
set -u
BIN=$HOME/.fastshare/server/bin
P=55460
T=/tmp/fs-restore-pg
LATEST=$(ls -1t $HOME/.fastshare/server/backups/fastshare-*.dump 2>/dev/null | head -1)
[ -n "$LATEST" ] || { echo NO_BACKUP; exit 1; }
echo LATEST=$(basename "$LATEST")
ss -ltn | grep -q ":$P " && { echo PORT_BUSY; exit 1; }
rm -rf -- "$T"
initdb -D "$T" -U drill --auth=trust > /tmp/fs-restore-init.log 2>&1 || { echo INITDB_FAIL; exit 1; }
pg_ctl -D "$T" -l /tmp/fs-restore-pg.log -o "-p $P -k /tmp -c listen_addresses=127.0.0.1" start > /dev/null 2>&1 < /dev/null
for i in $(seq 1 30); do pg_isready -q -h 127.0.0.1 -p $P && break; sleep 1; done
cleanup() { pg_ctl -D "$T" stop -m fast > /dev/null 2>&1; rm -rf -- "$T"; }
trap cleanup EXIT
createdb -h 127.0.0.1 -p $P -U drill restored
pg_restore -h 127.0.0.1 -p $P -U drill -d restored --no-owner --no-acl "$LATEST" 2> /tmp/fs-restore.err
echo RESTORE_EXIT=$?
TABLES=$(psql -h 127.0.0.1 -p $P -U drill -d restored -tAc "SELECT tablename FROM pg_tables WHERE schemaname='public' ORDER BY 1")
echo TABLES=$(echo $TABLES | wc -w)
mismatch=0
for t in $TABLES; do
  r=$(psql -h 127.0.0.1 -p $P -U drill -d restored -tAc "SELECT count(*) FROM \"$t\"")
  l=$(bash -c ". $BIN/pgenv.sh && psql -tAc 'SELECT count(*) FROM \"$t\"'")
  [ "$r" = "$l" ] && m=OK || { m=DIFF; mismatch=$((mismatch + 1)); }
  echo "$t restored=$r live=$l $m"
done
echo MISMATCH=$mismatch
echo ALEMBIC=$(psql -h 127.0.0.1 -p $P -U drill -d restored -tAc 'SELECT version_num FROM alembic_version' 2>/dev/null)
echo DRILL=done
