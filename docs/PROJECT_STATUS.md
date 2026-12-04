# FastShare Project Status

Last updated: 2026-12-04. Status categories are kept separate: a feature that is implemented and unit-tested is not claimed as device-tested.

| Area | Implemented | Unit-tested | Integration-tested | Physical-device-tested |
|------|-------------|-------------|--------------------|------------------------|
| Gesture state machine (Android, pure Kotlin) | Yes | Yes (51 tests) | n/a | Not verified |
| Backend config profiles (dev/test/prod refuses insecure) | Yes | Yes | n/a | n/a |
| Device registration, hashed opaque tokens, rotate/revoke, rate limits | Yes | Yes (17 tests) | Yes (Postgres) | n/a |
| Pairing codes and paired-only device list | Yes | Yes | Yes (Postgres) | Not verified |
| Target-bound transfers, server state machine, streamed upload checks, single-use grants | Yes | Yes (41 tests) | Yes (Postgres) | Not verified |
| Authenticated WebSocket signaling | Yes | Yes (17 tests) | No | Not verified |
| API contract fixtures (`shared/contract/`) | Yes | Yes (19 fixtures) | n/a | n/a |
| PostgreSQL / Redis stores, Alembic migration | Yes | n/a | Yes (7 tests, upgrade/check/roundtrip) | n/a |
| S3 blob store | Yes | No | No (no S3 endpoint available) | n/a |
| Android networking, identity, streaming transfer | No | No | No | Not verified |
| CameraX + MediaPipe hand tracking | No | No | No | Not verified |
| Paired cross-device drop | Backend groundwork only | No | No | Not verified |
| Update system | Backend endpoint only | No | No | Not verified |
| UI, uz/en localization, accessibility | No | No | No | Not verified |
| CI workflow | Broken baseline (YAML parse error, obsolete sdkmanager step) | n/a | n/a | n/a |

Nothing has been pushed to origin main yet. Measured numbers live in `docs/TESTING.md`.
