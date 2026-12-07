#!/usr/bin/env bash
# Sourced by the FastShare server scripts: exports PG* for the live database from server.env.
# The password is only placed in the environment; nothing here prints it.
FS_SERVER_DIR=${FS_SERVER_DIR:-$HOME/.fastshare/server}
eval "$(python3 - "$FS_SERVER_DIR/server.env" <<'EOF'
import shlex
import sys
import urllib.parse

url = ''
for line in open(sys.argv[1], encoding='utf-8'):
    if line.startswith('FASTSHARE_DATABASE_URL='):
        url = line.split('=', 1)[1].strip().strip('"').strip("'")
u = urllib.parse.urlsplit(url.replace('+asyncpg', ''))
vals = {
    'PGHOST': u.hostname or '',
    'PGPORT': str(u.port or 5432),
    'PGUSER': urllib.parse.unquote(u.username or ''),
    'PGDATABASE': u.path.lstrip('/'),
    'PGPASSWORD': urllib.parse.unquote(u.password or ''),
}
print(' '.join('%s=%s' % (k, shlex.quote(v)) for k, v in vals.items()))
EOF
)"
export PGHOST PGPORT PGUSER PGDATABASE PGPASSWORD
case "$PGPORT" in 5432|5433|5434) echo 'refusing: ports 5432-5434 are off limits' >&2; exit 3 ;; esac
[ -n "$PGDATABASE" ] || { echo 'no FASTSHARE_DATABASE_URL in server.env' >&2; exit 3; }
