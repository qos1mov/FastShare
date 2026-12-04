# FastShare

**Physical cross-device photo sharing for Android**

Press and hold a photo on one phone, move your hand toward another phone, and drop it. FastShare makes photo transfer feel like moving a physical object between devices.

> **Honest note:** True pixel-perfect screen-to-screen dragging is not possible with current public Android APIs. FastShare uses a carefully designed hybrid interaction (presence + drag state + drop target + optional camera gesture) and documents all limitations clearly.

## Status

🚧 **Under active development** (Phase 0 → Phase 1)

- Architecture & threat model: ✅
- Project skeleton: in progress
- End-to-end transfer: planned
- Advanced gesture mode: planned (opt-in)

## Repository Structure

```
FastShare/
├── android/          # Kotlin + Jetpack Compose Android app
├── backend/          # Backend API + WebSocket signaling
├── shared/           # Shared API contracts / models
├── infrastructure/   # Docker, deployment configs
├── docs/             # Architecture, roadmap, threat model
├── tests/            # Cross-cutting tests
└── .github/          # CI/CD workflows
```

## Quick Start (Development)

### Prerequisites
- JDK 17+
- Android Studio / Android SDK (API 26+)
- Docker (for backend)

### Backend
```bash
cd backend
# (instructions will be added after skeleton is complete)
```

### Android
```bash
cd android
./gradlew assembleDebug
```

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Implementation Roadmap](docs/IMPLEMENTATION_ROADMAP.md)

## License

Apache License 2.0 (see LICENSE)

## Author

Built by Muhammadrasul Qosimov (@qos1mov)
