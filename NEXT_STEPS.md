# FastShare Next Steps

Resume from the first unchecked item. Every checked box is backed by a measured run recorded in `docs/TESTING.md`.

- [x] Stage A: baseline, audit, push rights, CI failure causes (YAML parse error at ci.yml:33, obsolete `sdkmanager tools`)
- [x] Stage B1: GestureStateMachine fix, 51 tests
- [x] Stage F1/F2: backend restructure and security
- [x] Backend tests: 80 unit, 7 integration (local Postgres 55440, Redis 56390), ruff and mypy clean, 19 contract fixtures
- [x] Android networking, identity, config: per-build-type base URL, https-only release, one OkHttpClient, Keystore AES-GCM token, 401 recovery once; ContractTest parses all 19 fixtures
- [x] Gallery and streaming transfer: paged gallery, streaming upload, SHA-256-verified download into a pending MediaStore entry; repository tests for success, checksum mismatch, server error and cancel
- [x] CameraX + MediaPipe hand pipeline: tasks-vision 1.2.3, SHA-pinned model, classifier, mapper, controller, live Hand Transfer screen (hardware not verified)
- [ ] Paired cross-device drop and docs/HARDWARE_TEST_PROTOCOL.md
- [ ] Update system
- [ ] UI, localization, accessibility, capability profiles
- [ ] Toolchain, R8, ktlint, CI and release workflows
- [ ] Docs and final self-review
- [ ] Push to origin main, green CI
