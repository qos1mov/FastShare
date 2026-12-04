# FastShare Implementation Roadmap

**Last updated:** 2026-12-04

## Phase 0 – Foundation (Current)
- [x] Environment inspection
- [x] Repository created (qos1mov/FastShare)
- [x] Architecture & Threat Model document
- [ ] Project skeleton (Android + Backend + CI)
- [ ] README + LICENSE + CONTRIBUTING

## Phase 1 – Vertical Slice (MVP Core)
Acceptance criteria:
- Device can register and appear as online
- Two devices can see each other
- User can select a photo and start a transfer
- Receiver can accept and save the photo to gallery
- Basic progress + error handling

Tasks:
1. Backend: Device registration + heartbeat + WebSocket presence
2. Backend: Transfer session + temporary upload/download
3. Android: Gallery (MediaStore)
4. Android: Device list + simple transfer UI
5. End-to-end happy path test

## Phase 2 – Interaction & Polish
- Long-press → drag state on source
- Drop target animation on receiver
- Explicit authorization flow
- Transfer state machine with cancellation/retry
- Checksum verification
- Offline / weak network handling

## Phase 3 – Advanced Gesture (Optional)
- MediaPipe Hand Landmarker integration (opt-in)
- Benchmarks on mid-range and low-end devices
- Clear UX for enabling/disabling camera tracking
- Document real-world reliability

## Phase 4 – Production Hardening
- Full security review
- Rate limiting, size limits, validation
- CI/CD with signed release APK
- Automatic update mechanism
- Accessibility + localization readiness
- Performance & battery measurements

## Phase 5 – Release
- GitHub Release with APK + checksum
- Public documentation of limitations
- Device testing matrix

---

### Immediate Next Steps (this session)
1. Create complete project skeleton
2. Implement backend skeleton (Ktor or lightweight Node)
3. Implement Android app skeleton with Compose
4. Write unit tests for state machines
5. First commit + push to main
6. Basic GitHub Actions workflow
