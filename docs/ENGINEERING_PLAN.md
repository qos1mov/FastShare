# FastShare Engineering Plan

This plan follows the stage order in ROADMAP.MD section 18 and maps each stage to the audit ids in `docs/PROJECT_AUDIT.md`.

| Stage | Scope | Audit ids | Exit criteria |
|-------|-------|-----------|---------------|
| A Verify | Baseline, push rights, CI causes, audit | all | Audit written; baseline recorded verbatim |
| B1 Gesture | Fix GestureStateMachine logic, explicit transition table, timestamp guards, 40+ tests | G1-G7 | `testDebugUnitTest` green for the right reason |
| F1 Backend structure | Config profiles, /api/v1 routers, storage protocols (memory, Postgres, Redis, S3), health and readiness, logging, cleanup | P1-P3, S9, S12, W4 | Dev profile starts with no external services |
| F2 Security | Hashed opaque tokens, rotate and revoke, rate limits, pairing, target-bound transfers, server state machine, streaming upload with magic bytes and SHA-256, single-use download grants, authenticated WebSocket | S1-S11, W1-W3, C1 | Every threat in ROADMAP section 8 has a passing test |
| Backend tests | pytest suite, ruff, mypy, Postgres and Redis integration tests (local pg_ctl and valkey; Docker unavailable) | P2 | ruff, mypy and pytest green |
| B/C Android network | Build config per environment, shared OkHttp, Keystore-encrypted token, 401 recovery, WebSocket reconnect, contract tests | N1-N5, D1-D3 | No hardcoded URL; release has no cleartext |
| C Gallery and transfer | Paged gallery, partial access, streaming upload and download into pending MediaStore with SHA-256, cancellation, history | U1-U3, T1-T7 | No readBytes on transfer paths; MockWebServer tests |
| D Camera and gestures | CameraX plus MediaPipe Hand Landmarker, pure-Kotlin gesture layer | H1, H2, G8 | Model and native libs in APK; gesture tests green |
| E Spatial drop | Paired hybrid correlation design, hardware test protocol | - | Correlation unit-tested; hardware parts marked unverified |
| Update system | Version endpoint, APK hash and signing-cert verification | C1 | Verification decisions unit-tested |
| G Product quality | Design system, uz/en strings, accessibility, capability profiles | U4-U8 | No HardcodedText or MissingTranslation in lint |
| Toolchain and CI | R8 keep rules, ktlint, CI rewrite, release workflow | B1, B2 | All CI jobs green on main |
| Docs and review | Docs match reality; grep audit | Docs drift | Grep audit clean or justified |
| H Delivery | Conventional commits, push to origin main, green CI | - | Remote main equals local HEAD; CI success |

## Known external blockers

- No physical Android device is attached, so hand tracking, two-phone transfer and Galaxy A3 (2017) results will be recorded as Not verified with a test protocol.
- No signing secrets exist, so a signed GitHub Release cannot be produced; release.yml will fail clearly naming the missing secrets.
- Docker is not installed, so integration tests run against local PostgreSQL 18.6 and Valkey 9.1.2 locally and service containers in CI.
