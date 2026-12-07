# FastShare Session Status

This file exists for session recovery. Detailed status: `docs/PROJECT_STATUS.md`; measured numbers: `docs/TESTING.md`; release process: `docs/RELEASE.md`.

- Baseline commit: `ce2f8ed`. All later work is local commits on main; nothing is pushed yet (push waits for review approval).
- Latest commits: 5b273da (docs), 1d11e77 (release tag-collision warning), 393c58e (release job in ci.yml), 53b24da (conditional signing), 705b06b (configurable version and prod URL guard).
- Release automation decision: the `release` job in ci.yml runs on push to main after all 11 other jobs; versionCode = 10100 + run_number, versionName = 0.1.<versionCode - 10000>, tag v<versionName>; contents: write at job level only. No tag-triggered workflow.
- Signing: keystore only at ~/.fastshare/release on the VPS (0700 dir, 0600 files). Back it up offline; never regenerate it once a release exists. The 4 FASTSHARE_KEY* secrets and the variable FASTSHARE_RELEASE_CERT_SHA256 are set on qos1mov/FastShare.
- Blocker: repository variable FASTSHARE_PROD_URL is unset (no real host is documented). The release job fails by design until `gh variable set FASTSHARE_PROD_URL -R qos1mov/FastShare --body 'https://<real-host>/'` is run.
- Measured 2026-12-05 at 5b273da: backend 134 unit + 7 integration, ruff and mypy clean; Android 178 + 9 Robolectric, full Gradle chain GRADLE_EXIT=0; actionlint 1.7.12 clean; repo_validate OK.
- Backend env names: FASTSHARE_DATABASE_URL (alembic), FASTSHARE_TEST_DATABASE_URL and FASTSHARE_TEST_REDIS_URL (integration). Run tools as backend/.venv/bin/python -m ...; `.venv/bin/activate` points at the nonexistent /home/muhamad/MR/FastShare path.
- Hardware: no phone attached; every on-device item is NOT VERIFIED.
- Local test services: PostgreSQL 55440 (/tmp/fs-pg), Redis 56390. Never touch ports 5432-5434.
- Untracked ROADMAP.MD is the user's directive; never commit or modify it.
- Gradle: one build at a time, detached with setsid nohup ... < /dev/null & to /tmp/fs-gradle-*.log.
- Final production mission: Stage A done (see docs/TESTING.md "Stage A baseline"): backend 140 unit + 7 integration, Android 246 tests (237 JVM + 9 Robolectric), lint 0 errors / 25 warnings, release APK R8 unsigned locally; actionlint not installed. Next: Stage B.
- Stage B in progress (2026-12-06, HEAD 4ce71c2, main 15 ahead of origin/main, unpushed): backend 151 unit + 7 integration, ruff/mypy clean; Android 275 tests (266 JVM + 9 Robolectric), lint 0 errors / 25 warnings, GRADLE_EXIT=0. Open Stage B items are listed in NEXT_STEPS.md. Merge to main and any release need explicit user permission.
- Stage B close-out (2026-12-07): HEAD 72674ba, 6 local commits ahead of origin/main (unpushed). Backend 223 unit + 7 integration; Android 342 tests, lint 0 errors / 13 warnings, GRADLE_EXIT=0. HAND_TRANSFER: 14 COVERED, 15 FIXED, 7 NOT VERIFIED, 0 GAP. Next: Step 4 (Funnel home server, signed APK), then Stages C-H.
<!-- stage-gh -->
- Stages C-H done; see docs/FINAL_REPORT.md. Device behaviour NOT VERIFIED until reported from phones.
