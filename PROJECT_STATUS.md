# FastShare Session Status

This file exists for session recovery. Detailed status lives in `docs/PROJECT_STATUS.md`, measured numbers in `docs/TESTING.md`, defects in `docs/PROJECT_AUDIT.md`.

- Baseline commit: `ce2f8ed`. Local commits since: docs, gesture fix (51 tests), backend v1 API, durable stores and migration, backend test suites (80 unit, 7 integration), contract fixtures.
- Not pushed yet. Push identity: gh account `mrdevs2011` has push and admin on qos1mov/FastShare.
- Current stage: Android networking, identity, gallery and streaming transfer.
- Local test services: PostgreSQL on 55440 (`/tmp/fs-pg`), Redis on 56390. They may stop between sessions; restart with the commands in `docs/TESTING.md`.
- Port 8765 belongs to another FastShare copy in /home/muhamad/MR; use 8766 for smoke tests.
- Untracked `ROADMAP.MD` is the user's directive; never commit or modify it.
- Long Gradle runs: `setsid nohup ... &` writing to `/tmp/*.log`; never run two Gradle builds at once.
