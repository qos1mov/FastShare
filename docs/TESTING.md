# FastShare Testing

Every number below was measured on the development VPS (Arch Linux, Python 3.14.9, JDK 17) on 2026-12-04. Nothing here is copied from older docs.

## Backend (`backend/`)

Setup:

```bash
cd backend
python -m venv .venv
PYO3_USE_ABI3_FORWARD_COMPATIBILITY=1 .venv/bin/python -m pip install -r requirements-dev.txt
```

Quality gates:

| Command | Result |
|---------|--------|
| `.venv/bin/ruff format --check .` | 31 files already formatted |
| `.venv/bin/ruff check .` | All checks passed |
| `.venv/bin/python -m mypy app` (strict) | no issues found in 23 source files |
| `.venv/bin/python -m pytest -q` | 80 passed, 7 deselected (integration) |

Unit suites (`pytest -q`):

| File | Tests | Covers |
|------|-------|--------|
| `tests/test_devices.py` | 17 | registration, opaque token stored only as SHA-256, auth, token expiry boundary, rotate, revoke, per-IP and global rate limits, heartbeat presence expiry, single-use and expiring pairing codes, self-pairing, list scoped to paired devices |
| `tests/test_transfers.py` | 41 | full lifecycle, target required, unpaired and unknown target indistinguishable, path-traversal filenames, idempotency key, size/MIME/checksum validation, IDOR and ID guessing (404), role rules, single-use, expiring and transfer-bound download grants, MIME vs magic-byte mismatch, checksum mismatch, oversize and short uploads with blob cleanup, terminal states, skipped states, expiry on access, concurrent accept/reject (one winner), cleanup tolerant of failed deletes |
| `tests/test_ws.py` | 17 | header and first-frame auth, bad token, auth timeout and revoked token (close 4401), malformed and unknown frames, oversize frame (close 1009), forged and receiver offers refused, source taken from the session, offline receiver, newest-wins duplicate session (close 4409), presence |
| `tests/test_contract.py` | 5 | writes and compares 19 fixtures in `shared/contract/*.json`; checks no raw token or grant is in them |

Integration suite (PostgreSQL + Redis):

```bash
initdb -D /tmp/fs-pg -U fastshare --auth=trust -E UTF8
pg_ctl -D /tmp/fs-pg -o "-p 55440 -k /tmp -c listen_addresses=127.0.0.1" -l /tmp/fs-pg.log -w start
createdb -h 127.0.0.1 -p 55440 -U fastshare fastshare
redis-server --port 56390 --bind 127.0.0.1 --daemonize yes --save '' --appendonly no
FASTSHARE_TEST_DATABASE_URL=postgresql+asyncpg://fastshare@127.0.0.1:55440/fastshare \
FASTSHARE_TEST_REDIS_URL=redis://127.0.0.1:56390/0 \
  .venv/bin/python -m pytest -q -m integration -o addopts=''
```

Measured with PostgreSQL 18.6 and Valkey 9.1.2 (Redis protocol): 7 passed. Without the two URLs the suite fails (it never skips), so a misconfigured CI job cannot pass silently.

Migrations, measured against the same PostgreSQL on a clean schema: `alembic upgrade head` succeeds, `alembic check` reports "No new upgrade operations detected", and a `downgrade base` / `upgrade head` round trip succeeds.

## Android (`android/`)

| Command | Result |
|---------|--------|
| `./gradlew testDebugUnitTest` | 51 tests in `GestureStateMachineTest`, 0 failures, 0 errors, 0 skipped (BUILD SUCCESSFUL) |

The gesture suite includes timeout boundary tests (exactly at, 1 ms before and 1 ms after the timeout), a test proving nothing is sent while tracking is uncertain, duplicate and backwards timestamps, hysteresis, terminal states and a seeded random-sequence test.

Lint, release build, contract parsing, transfer and UI tests are added in later stages and recorded here when they run.

## Hardware

No phone was attached (`adb devices` lists none). Hand tracking, the two-phone drop and every device-specific behaviour are Not verified on hardware.

## Environment variable names (measured 2026-12-04)

The backend settings use the `FASTSHARE_` prefix. `alembic upgrade head` needs `FASTSHARE_DATABASE_URL`, and the integration suite needs `FASTSHARE_TEST_DATABASE_URL` and `FASTSHARE_TEST_REDIS_URL`. Plain `DATABASE_URL` / `REDIS_URL` are not read. With the correct names: alembic upgrade head exit 0, 7 integration passed; 110 unit passed (15 correlation).
