# Third-party notices

FastShare is licensed under the Apache License 2.0 (see LICENSE). It uses the components below under their own licenses.

## Android app

| Component | License |
|-----------|---------|
| AndroidX (core, lifecycle, activity, navigation, Compose, CameraX) | Apache-2.0 |
| MediaPipe Tasks Vision (`com.google.mediapipe:tasks-vision`) | Apache-2.0 |
| MediaPipe Hand Landmarker model (`hand_landmarker.task`, downloaded at build time with a pinned SHA-256 and bundled in the APK) | Apache-2.0 |
| OkHttp, Retrofit, Moshi (Square) | Apache-2.0 |
| kotlinx.coroutines (JetBrains) | Apache-2.0 |
| Coil | Apache-2.0 |
| Google Tink (`tink-android` 1.24.0): HPKE key wrapping of preload content keys | Apache-2.0 |

Test-only dependencies (JUnit, Robolectric, MockK, MockWebServer) are not shipped in the APK.

## Backend

The licenses below are taken from the installed package metadata (`importlib.metadata`).

| Package | License |
|---------|---------|
| fastapi 0.165.1 | MIT |
| starlette 1.10.0 | BSD-3-Clause |
| uvicorn 0.55.0 | BSD-3-Clause |
| websockets 17.4 | BSD-3-Clause |
| pydantic 2.14.4 | MIT |
| pydantic-settings 2.16.4 | MIT |
| python-multipart 0.0.34 | Apache-2.0 |
| SQLAlchemy 2.1.9 | MIT |
| greenlet 3.5.6 | MIT AND PSF-2.0 |
| asyncpg 0.32.0 | Apache-2.0 |
| alembic 1.20.1 | MIT |
| redis 8.2.0 | MIT |
| boto3 1.44.18 | Apache-2.0 |
