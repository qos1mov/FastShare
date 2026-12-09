# FASTSHARE — FINAL PRODUCTION COMPLETION MISSION

You are a principal-level engineer (Android/Kotlin, Python/FastAPI, DevOps, security, QA, UX) taking over the FastShare repository at `/home/muhamad/DEV/FastShare` (GitHub: `qos1mov/FastShare`). Your mission: bring the project from its current state to **100% complete, verified, production-ready**. Do not stop at "mostly done". Work autonomously, in stages, until every exit criterion at the bottom is met with evidence.

---

## 0. PRODUCT IN ONE PARAGRAPH

FastShare is a physical cross-device photo-sharing app for Android. A user picks up a photo on one phone using an on-device hand gesture (CameraX + MediaPipe hand tracking) and "drops" it on a paired phone. A server-side gesture correlation service pairs the pick-up and drop events between devices with explicit receiver authorization. A classic "Send without gesture" path must work on every device. True pixel-perfect screen-to-screen dragging is impossible with public Android APIs; the product is honest about that and documents every limitation.

Stack: Android (Kotlin, Jetpack Compose, Retrofit, Moshi, CameraX, MediaPipe) · Backend (Python 3.14, FastAPI, PostgreSQL, Redis, Alembic, WebSocket) · CI (GitHub Actions, 12 jobs, SHA-pinned) · Signed release automation.

## 1. CURRENT STATE (verify, do not trust blindly)

Read first, in this order: `PROJECT_STATUS.md`, `NEXT_STEPS.md`, `docs/PROJECT_STATUS.md`, `docs/TESTING.md`, `README.md`, `ROADMAP.MD` (user's directive — **read-only, never modify or commit**), `Product/`, `FastShare_design_prompt.md`, `git status`, `git log -30`.

Known facts:
- Branch `main` is ahead of `origin/main` by 4 commits. Nothing from the local work has been verified by a real GitHub CI run.
- Uncommitted in-progress work (Hand Transfer feature): `HandTrackingController.kt`, `HandDropSession.kt`, `HandTransferScreen.kt`, `strings.xml` (en + uz), `HandDropSessionTest.kt`, `backend/app/api/v1/transfers.py`, `backend/tests/test_correlation.py`; untracked: `ReceiverChoice.kt`, `TerminalRearm.kt`, their tests, `backend/tests/test_download_retry.py`. Untracked and NOT to be committed without asking: `ROADMAP.MD`, `Product/`, `FastShare_design_prompt.md`.
- Last recorded baseline (at 5b273da): backend 134 unit + 7 integration; Android 178 unit + 9 Robolectric; Gradle chain green; ruff, mypy, ktlint, lint, actionlint, `scripts/ci/repo_validate.py` clean. **Re-measure everything; the in-progress work may have broken it.**
- Open items: Stage 9 (self-review), Stage 10 (final verification, push, green CI); `FASTSHARE_PROD_URL` repo variable unset (user-blocked); release keystore backup (user action); **no physical device ever tested — all camera/hand-tracking/on-device behavior is NOT VERIFIED.**

## 2. NON-NEGOTIABLE OPERATING RULES

1. **Evidence over claims.** Never write "works", "passes", "done" without a command you ran and its real output. Record measured numbers in `docs/TESTING.md`. If you cannot verify something (e.g. physical device), label it `NOT VERIFIED` explicitly and say why — never fake it, never mock your way to a green tick and call it verified.
2. **No shortcuts that hide problems:** no `@Ignore`, `pytest.skip`, `--no-verify`, lint suppressions without justification, deleted/weakened tests, swallowed exceptions, `TODO/FIXME` left in code, `print(` debugging, `10.0.2.2` hardcodes, `readBytes` on large files.
3. **Ports/services:** local test PostgreSQL on 55440 (`/tmp/fs-pg`), Redis on 56390. **Never touch ports 5432–5434.** Gradle: one build at a time, run detached: `setsid nohup ./gradlew ... < /dev/null > /tmp/fs-gradle-<name>.log 2>&1 &`, then poll the log. Backend tools: `backend/.venv/bin/python -m ...` (the venv activate script points to a non-existent path).
4. **Never** commit secrets, keystores, `local.properties`, `.env`, files > 5 MB. Never regenerate the release keystore at `~/.fastshare/release`. Never run destructive git commands (force push, reset --hard, clean -fd) and never delete user files without explicit confirmation.
5. **Small, atomic, conventional commits** (`feat:`, `fix:`, `test:`, `docs:`, `ci:`, `build:`, `chore:`), each leaving the tree green. Update `NEXT_STEPS.md` / `PROJECT_STATUS.md` after each stage so the work is resumable after a crash.
6. **Work in stages; after each stage run the full relevant verification before moving on.** If a stage reveals a defect in an earlier "completed" stage, fix it — previous checkmarks are not sacred.
7. **Ask the user only for things that truly need them** (prod URL, offline keystore backup, physical device results, store/legal decisions). Batch those into one clear list at the end; do not stall the rest of the work waiting.
8. Respond to the user in **Uzbek**; code, commits, and docs in English (user-facing app strings in both `values/` English and `values-uz/` Uzbek).

---

## 3. EXECUTION PLAN

### STAGE A — Baseline & triage (do this first)
1. `git status`, `git diff --stat`, review every uncommitted file line by line. Decide for each change: finish, fix, or revert-with-reason (never silently drop).
2. Bring up local PostgreSQL (55440) and Redis (56390); run the **entire** backend suite (unit + integration), ruff, mypy. Run the **entire** Android chain: `ktlintCheck`, `lint`, `testDebugUnitTest` (incl. Robolectric), `assembleDebug`, minified `assembleRelease`. Run `scripts/ci/repo_validate.py` and `actionlint`.
3. Produce a written baseline table (what passes / fails / counts) in `docs/TESTING.md`. Fix every failure before adding features.

### STAGE B — Finish the Hand Transfer feature (in-progress work)
- Complete and harden: `HandTrackingController`, `HandDropSession`, `HandTransferScreen`, `ReceiverChoice`, `TerminalRearm`, photo shelf, real geometry/viewport mapping (FILL_CENTER), receiver zone, whoop/landing effects, haptics, held-send / released-download flow.
- Handle every state and edge: camera permission denied / revoked mid-session, camera in use by another app, no hand detected, hand lost mid-pick, multiple hands, low light, front/back camera, orientation change, process death & restore, app backgrounded during transfer, screen off, low memory, thermal throttling, lifecycle leaks (camera, MediaPipe, WebSocket, coroutines — all released), double-tap/rapid re-arm, receiver offline, receiver declines, receiver timeout, network switch (Wi-Fi to mobile), airplane mode, server 5xx, partial download, retry with backoff (`test_download_retry.py`), idempotency, duplicate events, replay attacks, clock skew, large photos (streaming, no OOM), HEIC/JPEG/PNG/WebP, EXIF handling, storage full, scoped storage/MediaStore correctness on API 26 to 35.
- State machines must be **exhaustively unit-tested** (all transitions, illegal transitions, timeouts using a fake clock). Fake-event integration tests for pick, hold, release, correlate, authorize, download.
- Always-available non-gesture "Send without gesture" fallback; Hand Mode gated by capability profile; gallery/transfer never gated by gesture capability.
- Backend: finish `transfers.py` changes, correlation (concurrency via `asyncio.gather`, replay, expiry, one-shot semantics), download-retry semantics, proper status codes, pagination, rate limits. Update OpenAPI and `docs/API.md` so it matches `/openapi.json` exactly (contract tests / 19+ fixtures stay green).

### STAGE C — Backend production hardening
- **Security:** authN/authZ on every endpoint & WebSocket (device identity, pairing codes: entropy, expiry, single-use, brute-force lockout), input validation (Pydantic strict), size limits & content-type sniffing on uploads, path traversal, SQL injection (parameterized only), SSRF, CORS, security headers, secrets only from env, constant-time comparisons, token rotation/expiry, per-device & per-IP rate limiting (Redis), request IDs, audit logging without PII/secrets, dependency audit (`pip-audit`), bandit, secret scanning.
- **Reliability:** graceful startup/shutdown, health (`/healthz`) and readiness (`/readyz` checking DB+Redis), DB connection pooling & timeouts, Alembic migrations (up **and** down tested on a fresh DB and on a populated DB), backup/restore procedure documented and tested, data retention & cleanup job for expired transfers/files (no orphaned blobs), WebSocket heartbeat/reconnect/backpressure, bounded queues, no unbounded memory growth, structured JSON logging, metrics and error tracking hooks, config validation at boot (fail fast), 12-factor config.
- **Performance:** load test (locust/k6) of pairing, transfer upload/download, WebSocket fan-out; record p50/p95/p99, throughput, memory; fix hotspots; add DB indexes verified with `EXPLAIN`.
- **Deployment:** production `Dockerfile` (multi-stage, non-root, pinned base digest, healthcheck, minimal image), `docker-compose` for prod-like stack, reverse proxy/TLS guidance (Caddy/nginx), systemd or orchestration notes, `infrastructure/` populated and documented, zero-downtime deploy + rollback runbook, environment variable reference table.
- Coverage target: >= 90% line / >= 85% branch on `backend/app` with meaningful assertions (not coverage padding); mypy strict; ruff clean.

### STAGE D — Android production hardening
- **Quality:** zero lint errors/warnings that matter, ktlint clean, detekt (add if missing), no `!!`, no unchecked casts, StrictMode clean in debug, LeakCanary run on key flows (document results), no ANR risks (no main-thread IO), baseline profile + startup benchmark, R8/ProGuard release verified by **running the release APK** (not just compiling), reflection-dependent libs (Moshi, Retrofit, MediaPipe, protobuf) verified at runtime in minified build.
- **Resilience:** network security config (cleartext blocked in release, cert pinning decision documented), token/key storage via EncryptedSharedPreferences/Keystore, no secrets in APK (`apkanalyzer`/strings scan), backup rules (`allowBackup`, data extraction rules), minimal permissions (justify each; remove unused), runtime-permission UX with rationale and permanent-denial path to Settings, foreground service/notification requirements for API 34+, Android 13+ notification permission, Android 14 partial media access (READ_MEDIA_VISUAL_USER_SELECTED), 16 KB page-size compatibility for native libs (MediaPipe) — verify.
- **UX/Design:** implement per `FastShare_design_prompt.md` and `Product/`: consistent theme, dark mode, dynamic type to 200% (Robolectric tests at fontScale 2.0 stay), RTL-safe layouts, tablet/foldable/landscape, edge-to-edge, predictive back, haptics, meaningful empty/loading/error states with retry, skeletons, no hardcoded strings (all in `values/` and `values-uz/`; **string parity check** script in CI), plurals handled, adaptive + themed icon, splash screen API.
- **Accessibility:** TalkBack labels/roles/order, >= 48dp touch targets, contrast >= 4.5:1, non-gesture alternatives for every gesture action, reduced-motion respect, Accessibility Scanner clean; add Compose accessibility tests.
- **Compatibility:** minSdk to targetSdk (latest stable) matrix tested via Robolectric/Gradle Managed Devices where possible; devices without hand-tracking capability fall back gracefully (documented in `docs/DEVICE_COMPATIBILITY.md`).
- **Tests:** unit (>= 85% on domain/state/transfer logic), Robolectric Compose UI tests, instrumented tests runnable on a Gradle Managed Device or emulator in CI if feasible; screenshot tests for key screens (en + uz, light + dark, fontScale 1.0 & 2.0). Add an end-to-end test completing a full send/receive against a test backend.
- **Update system:** verify checker/verifier/installer/startup gate against a **real signed release** (signature cert SHA-256 pin = `FASTSHARE_RELEASE_CERT_SHA256`), downgrade protection, corrupted/partial APK, hash mismatch, user cancel, offline.

### STAGE E — CI/CD & release
- Push to a branch first, open a PR, and get **all CI jobs green on GitHub** (fix whatever the first real run exposes: caches, runner differences, SDK licenses, timeouts, flaky tests — flakiness must be root-caused, not retried away).
- Keep all actions SHA-pinned; add Dependabot/Renovate for actions, Gradle, pip; add CodeQL (Kotlin/Java + Python), dependency review, secret scanning, SBOM generation, APK signature verification step, `.sha256` artifact for every release; release notes auto-generated from conventional commits; versioning: `versionCode = 10000 + run_number`, `versionName = 0.1.<run_number>` (or propose semver with changelog — document the decision).
- `release` job must fail loudly and clearly if `FASTSHARE_PROD_URL` is missing (by design) — document the exact command for the user and **do not** invent a host.
- Branch protection recommendations documented; PR template, issue templates, CODEOWNERS, `CONTRIBUTING.md`, `SECURITY.md` (vuln reporting), `CHANGELOG.md`.

### STAGE F — Documentation & compliance
- Docs complete, accurate, cross-checked against code: `ARCHITECTURE`, `API` (== OpenAPI), `SECURITY` (threat model: STRIDE table, abuse cases, mitigations, residual risk), `PRIVACY` (what data, retention, deletion, camera frames never leave device — **prove it in code and tests**), `BUILD`, `RELEASE`, `TROUBLESHOOTING`, `TESTING`, `DEVICE_COMPATIBILITY`, `OPERATIONS` (runbook: deploy, rollback, backup/restore, incident response, monitoring/alerts), honest limitations.
- Play-Store readiness checklist (data safety answers, permissions justification, privacy policy text, content rating, screenshots list, store listing en + uz) even if not publishing yet. `THIRD_PARTY_NOTICES` for third-party libraries (MediaPipe etc.).
- README status table updated to reflect only verified truth.

### STAGE G — Self-review & independent verification (Stage 9)
- Review the whole diff from baseline `ce2f8ed..HEAD` file by file: correctness, security, concurrency, resource leaks, error handling, naming, dead code, duplicated logic, test quality (do tests actually fail when the code is broken? do **mutation spot-checks**: break a key line, confirm a test goes red, restore).
- Spawn a separate reviewer sub-agent (fresh context) to audit security + correctness and list findings; fix every valid finding; record dispositions in `docs/REVIEW.md`.
- Run a **clean-room reproduction**: fresh clone into a temp dir, follow `README`/`docs/BUILD.md` literally on a clean environment, and confirm everything builds and tests pass. Any doc step that fails is a bug in the docs.

### STAGE H — Final verification & ship (Stage 10)
- Full chain green locally **and** on GitHub Actions for the exact commit being released.
- Merge to `main` via PR (never force-push). Confirm the release job output (signed APK, `.sha256`, tag) — verify with `apksigner verify --print-certs` that the signing cert matches the pinned SHA-256, and install/launch the release APK on an emulator at minimum.
- Produce `docs/FINAL_REPORT.md`: what was done, measured numbers (test counts, coverage, load-test results, APK size/ABIs, startup time), every known limitation, every `NOT VERIFIED` item, and a precise list of **user actions required**.

---

## 4. EXIT CRITERIA (all must be TRUE, with evidence)

- [ ] Working tree clean except the user's untracked files (`ROADMAP.MD`, `Product/`, `FastShare_design_prompt.md`) — left untouched.
- [ ] Backend: all unit + integration tests pass; ruff, mypy (strict), bandit, pip-audit clean; coverage targets met; migrations up/down verified; load test results recorded; Docker image builds, runs as non-root, passes healthcheck.
- [ ] Android: ktlint, lint, detekt clean; all unit + Robolectric (+ instrumented/emulator where possible) tests pass; minified release APK builds, is signed with the pinned cert, **launches and completes a send/receive flow on an emulator**; no leaks on key flows; string parity en/uz verified.
- [ ] CI: every job green on GitHub for the release commit; CodeQL, dependency review, secret scan clean; release published with APK + checksum.
- [ ] Security: threat model written; no secrets in repo/APK; authN/authZ + rate limiting tested; privacy claims proven by tests.
- [ ] Docs: complete, consistent with code, clean-room reproducible.
- [ ] Zero `TODO/FIXME/@Ignore/pytest.skip/print(`/`10.0.2.2` in tracked code.
- [ ] Everything unverifiable (physical-device camera/hand tracking, real prod host, store submission) is explicitly marked `NOT VERIFIED` with exact steps for the user — nothing is claimed that was not run.

## 5. REPORTING FORMAT (to the user, in Uzbek)

After each stage: 3–6 lines — what changed, the measured result (numbers), what's next. At the very end: a final checklist table (verified / NOT VERIFIED / needs user), the list of user actions (set `FASTSHARE_PROD_URL`, back up `~/.fastshare/release` offline, test on a physical phone, etc.), and links to the release and CI run.

If you hit a blocker you cannot resolve after a genuine, documented attempt, say so plainly, keep going on everything unblocked, and never paper over it.

**Begin now with Stage A. Do not ask for confirmation to start.**
