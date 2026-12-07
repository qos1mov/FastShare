# Deploy

## Home server via Tailscale Funnel

A single-host deployment on the developer PC (`nix`, Arch Linux). Phones reach it over a public HTTPS Funnel URL:

    https://<host>.<tailnet>.ts.net:8443/

The Funnel on port 443 of this node serves a different service (127.0.0.1:5000) and must stay untouched; FastShare uses Funnel port 8443.

**The server is down whenever the PC is off, asleep or offline.** Phones then see network errors and retry; nothing is lost on the phone, but pending transfers expire on their normal TTL.

### Layout

| Part | Where | Unit |
| --- | --- | --- |
| PostgreSQL | 127.0.0.1:55450, data in `~/.fastshare/server/pg` | `fastshare-pg.service` |
| Redis | 127.0.0.1:56400, config `~/.fastshare/server/redis.conf` | `fastshare-redis.service` |
| Blobs | `~/.fastshare/server/blobs` (local disk) | - |
| Backend | 127.0.0.1:8000, prod profile | `fastshare-backend.service` |
| Public HTTPS | Tailscale Funnel :8443 -> 127.0.0.1:8000 | `tailscaled` |

All units are `systemctl --user` units; user linger is enabled so they start at boot without a login.
Ports 5432-5434 and the test ports 55440 / 56390 are not used by this deployment.

### Configuration

`~/.fastshare/server/server.env` (mode 0600, never committed) holds the production settings:

- `FASTSHARE_PROFILE=prod`, `FASTSHARE_DEBUG=false`
- `FASTSHARE_DATABASE_URL` and `FASTSHARE_REDIS_URL` (with generated passwords kept in `pg.pw` / `redis.pw`, both 0600)
- `FASTSHARE_BLOB_BACKEND=local`, `FASTSHARE_ALLOW_LOCAL_BLOBS_IN_PROD=true`, absolute `FASTSHARE_BLOB_LOCAL_DIR`

The prod profile refuses local blobs unless the opt-in is set and the directory is absolute (see `backend/tests/test_config_prod.py`).

The backend runs as `backend/.venv/bin/python -m uvicorn app.main:app --host 127.0.0.1 --port 8000 --proxy-headers --forwarded-allow-ips 127.0.0.1`. Do not call `.venv/bin/uvicorn` directly: its shebang may point at an old venv path.

### Migrations

    cd backend
    set -a; . ~/.fastshare/server/server.env; set +a
    .venv/bin/python -m alembic upgrade head

### Start, stop, logs

    systemctl --user start fastshare-pg fastshare-redis fastshare-backend
    systemctl --user stop fastshare-backend
    systemctl --user restart fastshare-backend      # after a git pull
    systemctl --user status fastshare-backend
    journalctl --user -u fastshare-backend -f

Funnel:

    tailscale funnel --bg --https=8443 http://127.0.0.1:8000   # enable
    tailscale funnel --https=8443 off                          # disable
    tailscale funnel status

### Health checks

    curl https://<host>.<tailnet>.ts.net:8443/healthz
    curl https://<host>.<tailnet>.ts.net:8443/readyz   # database, presence, blob_store

`/openapi.json` and `/docs` return 404 under the prod profile by design.

End-to-end smoke test over the public URL (standard library only; registers and pairs two
throwaway devices, sends a PNG through create, upload, accept, download with a sha256 check and
complete, expects 401 for a bad token and 429 with Retry-After, then revokes both devices):

    python3 scripts/smoke_public.py <public-url>

It prints one `ok` line per step and `SMOKE PASSED`; any failure exits 1 with a `FAIL` line.

An end-to-end smoke test (register two devices, pair, create, upload, accept, download with a SHA-256 check, complete, then revoke the test devices) ran against the public URL and passed.

### App build

The release APK takes the server URL at build time:

    FASTSHARE_PROD_URL=https://<host>.<tailnet>.ts.net:8443/ ./gradlew -PfastshareRequireProdUrl=true assembleRelease

Signing uses the keystore in `~/.fastshare/release` (never in the repo). CI reads the URL from the repository variable `FASTSHARE_PROD_URL`.

### Backups

The scripts and units live in `deploy/home-server/` and are installed to `~/.fastshare/server/bin` and `~/.config/systemd/user`:

    install -m 700 -D deploy/home-server/pgenv.sh  ~/.fastshare/server/bin/pgenv.sh
    install -m 700 -D deploy/home-server/backup.sh ~/.fastshare/server/bin/backup.sh
    install -m 644 deploy/home-server/fastshare-backup.service deploy/home-server/fastshare-backup.timer ~/.config/systemd/user/
    systemctl --user daemon-reload
    systemctl --user enable --now fastshare-backup.timer

- `fastshare-backup.timer` runs `backup.sh` every night at 03:30 (`Persistent=true`: a run missed while the PC was off happens at the next boot).
- `backup.sh` takes a `pg_dump -Fc` of the live database, writes it as `.part`, verifies it with `pg_restore -l`, then renames it to `~/.fastshare/server/backups/fastshare-<UTC time>.dump`. The newest 14 are kept (`FASTSHARE_BACKUP_KEEP`). The directory is 0700.
- `pgenv.sh` reads the connection from `server.env` into the environment only; nothing prints the password. It refuses ports 5432-5434.

Manual backup and its log:

    systemctl --user start fastshare-backup.service
    journalctl --user -u fastshare-backup.service -n 5

Restore drill (safe, does not touch the live database): `deploy/home-server/restore_drill.sh` restores the newest dump into a throwaway PostgreSQL on 127.0.0.1:55460, compares the row count of every table with the live database (read-only queries) and removes the throwaway cluster. Last drill, 2026-12-07: every table matched (`MISMATCH=0`), alembic revision `0002`.

Real restore (destructive; only after a confirmed data loss):

    systemctl --user stop fastshare-backend
    . ~/.fastshare/server/bin/pgenv.sh
    pg_restore --clean --if-exists --no-owner --no-acl -d "$PGDATABASE" ~/.fastshare/server/backups/fastshare-<time>.dump
    systemctl --user start fastshare-backend
    curl https://<host>.<tailnet>.ts.net:8443/readyz

Blobs (`~/.fastshare/server/blobs`) are not in the dump. Every transfer expires on its TTL, so losing blobs only fails transfers that were pending at that moment.

**The dumps sit on the same disk as the database.** They protect against a bad migration or a mistaken delete, not against a disk failure. Copy `~/.fastshare/server/backups` and, offline, `~/.fastshare/release` (the signing key) to another disk regularly.

### Boot order

`deploy/home-server/wait-db.conf` is a drop-in for `fastshare-backend.service` (`~/.config/systemd/user/fastshare-backend.service.d/`): the backend waits up to 60 s for PostgreSQL to accept connections, so the first requests after a power loss do not fail with "the database system is starting up".

## Automatic updates (every push to main)

Every push to main runs the CI release job, which publishes a signed GitHub release `v0.1.N`.
On the home server the user timer `fastshare-release-sync.timer` (every 10 minutes) runs
`deploy/home-server/release_sync.sh`: it downloads the newest release, checks the APK against its
`.sha256`, `apksigner`, the expected signing certificate (`~/.fastshare/server/release-cert.sha256`,
a public hash, not a secret), the package name, the version name and a strictly higher versionCode,
then moves it into `~/.fastshare/server/releases/` and writes `latest.json` atomically. A failed
check leaves the published release untouched. The newest three APKs are kept.

With `FASTSHARE_APP_RELEASE_DIR` and `FASTSHARE_PUBLIC_BASE_URL` set in `server.env`, the backend
serves that release as mandatory from `GET /api/v1/app/version`, and the APK from
`GET /api/v1/app/apk`. The app checks on every resume and blocks until the update is installed.

    install -m 700 deploy/home-server/release_sync.sh ~/.fastshare/server/bin/release_sync.sh
    install -m 644 deploy/home-server/fastshare-release-sync.{service,timer} ~/.config/systemd/user/
    systemctl --user daemon-reload && systemctl --user enable --now fastshare-release-sync.timer
    systemctl --user start fastshare-release-sync.service     # run once now
    journalctl --user -u fastshare-release-sync.service -n 20 # what it did

Apps older than the first build with the own-host update allowlist cannot download updates by
themselves: install that one APK by hand (copy the .apk to the phone and open it). Later releases
arrive in the app.
