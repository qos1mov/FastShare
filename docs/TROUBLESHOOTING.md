# Troubleshooting

## Hand model download fails

`downloadHandModel` fails with a `GradleException` naming the URL and the expected SHA-256 on a network error, a timeout (30 s connect, 60 s read) or a checksum mismatch. Check network access to the URL, then rerun. A partial file is deleted automatically; a good copy is cached in `~/.gradle/caches/fastshare`, so delete that directory to force a fresh download.

## Debug app cannot reach the backend

Debug builds use `http://127.0.0.1:8000/`. Run `adb reverse tcp:8000 tcp:8000` so the emulator or a USB phone reaches the backend on the host, or pass `-PfastshareLocalUrl=http://<lan-ip>:8000/` (then add that host to the debug network security config). Release builds require https.

## Release build fails on the production URL

`fastshareRequireProdUrl=true but the release base URL is https://fastshare.invalid/` means `FASTSHARE_PROD_URL` is not set. In CI, set the repository variable (see `docs/RELEASE.md`). Local `assembleRelease` without that property still works.

## Release job fails before building

The first step names every missing secret or variable. Add them with `gh secret set` / `gh variable set`, never by pasting values into the workflow.

## Backend tools not found after `source .venv/bin/activate`

If the venv was created at another path, `activate` points at that old path. Call the tools through the interpreter instead: `.venv/bin/python -m pytest`, `-m ruff`, `-m mypy`, `-m alembic`.

## pip fails to build pydantic-core on Python 3.14

Install with `PYO3_USE_ABI3_FORWARD_COMPATIBILITY=1`.

## Integration tests

The local test services use non-default ports so they never clash with other databases: PostgreSQL on 55440 and Redis on 56390.

```bash
pg_ctl -D /tmp/fs-pg -o '-p 55440 -k /tmp' -l /tmp/fs-pg.log start
redis-server --port 56390 --daemonize yes
export FASTSHARE_DATABASE_URL=postgresql+asyncpg://fastshare@127.0.0.1:55440/fastshare
export FASTSHARE_TEST_DATABASE_URL=$FASTSHARE_DATABASE_URL
export FASTSHARE_TEST_REDIS_URL=redis://127.0.0.1:56390/0
.venv/bin/python -m alembic upgrade head && .venv/bin/python -m pytest -q -m integration
```

Plain `DATABASE_URL` and `REDIS_URL` are not read. Without the two test URLs the suite fails rather than skipping.

## uvicorn: address already in use

Another process holds the port. Pick a free one (`ss -ltn`), for example `--port 8766`.

## Gradle build stops without a result

A build started from a shell that exits is killed with it, leaving a log with no `BUILD SUCCESSFUL` or `FAILED` line. Start long builds with `setsid nohup ... < /dev/null &` (see `docs/BUILD.md`), and run one at a time.

## Container exits with "exec /usr/bin/sh: Permission denied"

Seen with rootless podman when the home directory carries a default ACL (for example `other::---`): image layers under `~/.local/share/containers` inherit it, so the image's non-root user (uid 10001) cannot run any binary, while uid 0 can. The image itself is fine. Build and run from storage without that ACL:

    podman --root /tmp/fs-podman-root --runroot /tmp/fs-podman-runroot build --format docker -t fastshare-backend backend

Use `--format docker`: the OCI format drops `HEALTHCHECK`. Docker and podman on a home without such an ACL need nothing extra.
