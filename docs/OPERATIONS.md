# Operations runbook (home server)

Setup is in [DEPLOY.md](DEPLOY.md). This page is for running it day to day. All units are systemd user units on the server host; in a non-login shell export `XDG_RUNTIME_DIR=/run/user/$(id -u)` first.

## Units

| Unit | Job |
|------|-----|
| `fastshare-pg` | PostgreSQL for production data (127.0.0.1 only) |
| `fastshare-redis` | Redis for presence and rate limits (127.0.0.1 only) |
| `fastshare-backend` | FastAPI on 127.0.0.1:8000; runs migrations before start |
| `fastshare-backup.timer` | nightly `pg_dump` |
| `fastshare-release-sync.timer` | every 10 min: fetch the newest signed GitHub release, verify it, publish `latest.json` |

## Everyday commands

    systemctl --user status fastshare-backend
    systemctl --user restart fastshare-backend          # after git pull
    journalctl --user -u fastshare-backend -n 100       # JSON logs with correlation ids
    systemctl --user list-timers 'fastshare-*'
    systemctl --user start fastshare-release-sync       # publish a new release now

Health: `GET /healthz` (process up) and `GET /readyz` (database and Redis reachable). End-to-end check from anywhere:

    python3 scripts/smoke_public.py https://<host>.<tailnet>.ts.net:8443/

## Incidents

| Symptom | Check | Fix |
|---------|-------|-----|
| Phones cannot connect | `tailscale funnel status`; is the PC awake? | wake the PC; re-enable the Funnel port |
| `/readyz` not 200 | `systemctl --user status fastshare-pg fastshare-redis` | start the failed unit, then restart the backend |
| Phones not offered a new release | `journalctl --user -u fastshare-release-sync -n 50` | a failed hash, signature or certificate check leaves the old release; fix the cause, then start the unit |
| 429 for many users | rate limit per device | raise `FASTSHARE_TRANSFER_RATE_PER_DEVICE_PER_MINUTE` in the env file and restart |
| Disk full | `du -sh ~/.fastshare/server/*` | expired blobs are removed by cleanup; old APKs keep only the newest 3 |

## Backup and restore

The backup timer writes dumps described in DEPLOY.md. Keep an offline copy of `~/.fastshare/release` (the signing keystore): losing it means phones cannot install future updates over the installed app.

## Limits

The server runs only while the PC is on and awake. Rate-limit buckets are per process; one worker is used.
