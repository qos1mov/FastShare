# FastShare Project Status

Last updated: 2026-12-04. Status categories are kept separate: a feature that is implemented and unit-tested is not claimed as device-tested. No phone has been attached, so the physical-device column is Not verified everywhere.

| Area | Implemented | Unit-tested | Integration-tested | Physical-device-tested |
|------|-------------|-------------|--------------------|------------------------|
| Gesture state machine (pure Kotlin) | Yes | Yes (51 tests) | n/a | Not verified |
| Gesture classifier, landmark features | Yes | Yes (14 tests, synthetic fixtures) | n/a | Not verified |
| Camera coordinate mapping, observation mapper | Yes | Yes (14 tests) | n/a | Not verified |
| Frame rate and latency stats | Yes | Yes (7 tests) | n/a | Not measured |
| CameraX + MediaPipe controller, live Hand Transfer screen | Yes | Lifecycle paths reviewed in code | No | Not verified |
| Backend config profiles (prod refuses insecure) | Yes | Yes | n/a | n/a |
| Device registration, hashed tokens, rotate/revoke, rate limits | Yes | Yes (17 tests) | Yes (Postgres) | n/a |
| Pairing codes and paired-only device list | Yes | Yes | Yes (Postgres) | Not verified |
| Target-bound transfers, server state machine, streamed upload checks, single-use grants | Yes | Yes (41 tests) | Yes (Postgres) | Not verified |
| Authenticated WebSocket | Yes | Yes (17 tests) | No | Not verified |
| API contract fixtures | Yes | Yes (19 fixtures, parsed by Android ContractTest) | n/a | n/a |
| PostgreSQL / Redis stores, Alembic migration | Yes | n/a | Yes (7 tests, upgrade/check/roundtrip) | n/a |
| S3 blob store | Yes | No | No (no S3 endpoint available) | n/a |
| Android networking, Keystore token, 401 recovery | Yes | Yes (11 tests) | No | Not verified |
| Streaming upload and verified download | Yes | Yes (8 I/O + 4 repository tests) | No | Not verified |
| Release HTTPS-only, cleartext in debug only | Yes | Checked in compiled merged resources | n/a | n/a |
| Paired cross-device drop | Backend pairing only | No | No | Not verified |
| Update system | Backend endpoint only | No | No | Not verified |
| UI polish, accessibility, capability profiles | Partial (uz/en strings, no hardcoded text per lint) | No | No | Not verified |
| CI workflow | Broken baseline (YAML parse error, obsolete sdkmanager step) | n/a | n/a | n/a |

Nothing has been pushed to origin main yet. Measured numbers live in `docs/TESTING.md`.
