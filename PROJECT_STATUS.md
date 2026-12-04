# FastShare Session Status

This file exists for session recovery. Detailed status lives in `docs/PROJECT_STATUS.md`, measured numbers in `docs/TESTING.md`, defects in `docs/PROJECT_AUDIT.md`.

- Baseline commit: `ce2f8ed`. All later work is local commits on main; nothing is pushed yet.
- Push identity: gh account `mrdevs2011` has push and admin on qos1mov/FastShare.
- Done: audit, gesture fix, backend v1 security rewrite with durable stores, backend tests, Android networking and identity, streaming transfer, gallery, CameraX + MediaPipe pipeline.
- Current stage: paired cross-device drop and hardware test protocol.
- Measured: Android 111 unit tests, lint 0 errors / 30 warnings; backend 80 unit + 7 integration, ruff and mypy clean.
- Hardware: no phone attached; every on-device item is not verified.
- Local test services: PostgreSQL on 55440 (`/tmp/fs-pg`), Redis on 56390. They may stop between sessions; restart with the commands in `docs/TESTING.md`.
- Port 8765 belongs to another FastShare copy in /home/muhamad/MR; use 8766 for smoke tests.
- Untracked `ROADMAP.MD` is the user's directive; never commit or modify it.
- Long Gradle runs: `setsid nohup ... &` writing to `/tmp/*.log`; never run two Gradle builds at once.
