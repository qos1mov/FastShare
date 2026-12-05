# Device Compatibility

## Minimum Requirements

| Item | Requirement |
|------|-------------|
| Android | 8.0 (API 26)+ |
| RAM | 2 GB recommended |
| Camera | Front camera preferred for Hand Transfer Mode |
| Storage | Enough free space for temporary transfer files |

## Samsung Galaxy A3 (2017)

- **Model**: SM-A320F / similar
- **Android**: up to 8.0
- **RAM**: 2 GB
- **SoC**: Exynos 7870, Mali-T830

### Findings (design-time)

- API 26 is the minimum we target so the OS version is compatible.
- The release APK ships the MediaPipe JNI library for armeabi-v7a (measured), so the runtime is present; speed on this SoC is unknown.
- Hand Transfer Mode (camera + ML) is therefore **not promised** on Galaxy A3 (2017).
- Fallback: classic device-list + confirm transfer still works if the backend is reachable.

### Status

| Feature | Status on A3 (2017) |
|---------|---------------------|
| Local gallery (MediaStore) | Expected to work |
| Device discovery / transfer via server | Expected to work |
| MediaPipe hand tracking | Runtime packaged (armeabi-v7a), CPU delegate (DEGRADED); not verified |
| Full physical hand-drop UX | Not supported |

Physical testing on Galaxy A3 has **not** been performed in this environment (no device attached).

## General Notes

- UWB is not required and not assumed.
- Bluetooth is not used; the app requests no Bluetooth permission.
- All hand inference is on-device when enabled.
- Always document real test results after hardware runs.

## Release APK ABIs (measured 2026-12-04, minified assembleRelease)

`unzip -l app-release-unsigned.apk` lists native libraries for arm64-v8a, armeabi-v7a, x86 and x86_64. `lib/armeabi-v7a/libmediapipe_tasks_jni.so` (11.4 MB) is present, so 32-bit ARM phones such as the Galaxy A3 2017 receive the MediaPipe runtime. CapabilityProfile runs those phones on the CPU delegate (DEGRADED). `assets/hand_landmarker.task` (7.8 MB) is packaged. APK size 80.0 MB. Running it on such a phone is NOT VERIFIED.

## Signed release APK ABIs (measured 2026-12-05)

The locally signed `app-release.apk` (versionCode 10001) contains `lib/` for arm64-v8a, armeabi-v7a, x86 and x86_64 and `assets/hand_landmarker.task`. armeabi-v7a is present, so the Galaxy A3 2017 receives the MediaPipe runtime. Running it on that phone is NOT VERIFIED.
