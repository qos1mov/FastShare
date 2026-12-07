#!/usr/bin/env bash
# FastShare server: pg_dump of the live database, written atomically, the newest N kept.
set -euo pipefail
BIN=$(cd "$(dirname "$0")" && pwd)
. "$BIN/pgenv.sh"
D=$FS_SERVER_DIR/backups
KEEP=${FASTSHARE_BACKUP_KEEP:-14}
umask 077
mkdir -p "$D"
chmod 700 "$D"
ts=$(date -u +%Y%m%dT%H%M%SZ)
tmp="$D/.fastshare-$ts.dump.part"
trap 'rm -f "$tmp"' EXIT
pg_dump -Fc --no-owner --no-acl -f "$tmp"
# A dump that pg_restore cannot list is not a backup.
pg_restore -l "$tmp" > /dev/null
mv "$tmp" "$D/fastshare-$ts.dump"
trap - EXIT
ls -1t "$D"/fastshare-*.dump | tail -n +$((KEEP + 1)) | xargs -r rm --
echo "backup ok fastshare-$ts.dump $(stat -c %s "$D/fastshare-$ts.dump") bytes, kept $(ls -1 "$D"/fastshare-*.dump | wc -l)"
