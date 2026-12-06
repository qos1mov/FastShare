# Deploy

## Home server via Tailscale Funnel

A single-host deployment on the developer PC (`nix`, Arch Linux). Phones reach it over a public HTTPS Funnel URL:

    https://webblender.tailc97dee.ts.net:8443/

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

    curl https://webblender.tailc97dee.ts.net:8443/healthz
    curl https://webblender.tailc97dee.ts.net:8443/readyz   # database, presence, blob_store

`/openapi.json` and `/docs` return 404 under the prod profile by design.

An end-to-end smoke test (register two devices, pair, create, upload, accept, download with a SHA-256 check, complete, then revoke the test devices) ran against the public URL and passed.

### App build

The release APK takes the server URL at build time:

    FASTSHARE_PROD_URL=https://webblender.tailc97dee.ts.net:8443/ ./gradlew -PfastshareRequireProdUrl=true assembleRelease

Signing uses the keystore in `~/.fastshare/release` (never in the repo). CI reads the URL from the repository variable `FASTSHARE_PROD_URL`.

### Backups

Back up `~/.fastshare/server/pg` (stop `fastshare-pg` first, or use `pg_dump -h 127.0.0.1 -p 55450`), the blobs directory and, offline, `~/.fastshare/release`.
