# FastShare Hardware Test Protocol

Status: **Not verified.** No physical phone has been attached to the build host. Every result table below is blank on purpose. Fill it in only from a real run, and record the device, Android version, app commit and date for each run.

What is verified without hardware, and where:

| Part | Evidence |
|------|----------|
| Gesture state machine | `GestureStateMachineTest` (JVM unit tests) |
| Landmark classifier and mapper | `GestureClassifierTest`, `HandObservationMapperTest` with synthetic landmarks |
| Receiver release detector and drop coordinators | `ReceiverReleaseDetectorTest`, `DropCoordinatorTest` with fake events |
| Server correlation (window, wrong receiver, duplicate, race) | `backend/tests/test_correlation.py` |

None of these prove that MediaPipe detects a real hand on a given camera, or that the two-phone flow works end to end. That is what this protocol is for.

## 1. Setup

1. Two Android phones, A (source) and B (receiver), both on the same network as the backend.
2. Backend running with the dev profile, reachable from both phones. For a debug build use `./gradlew assembleDebug -PfastshareLocalUrl=http://<host-ip>:8000/` and add the host to the debug network config if it is not loopback.
3. Install the same debug APK on both phones. Record its commit and `aapt2 dump badging` versionCode.
4. Note the photo used: file name, size in bytes and its SHA-256 on phone A.

| Field | Phone A | Phone B |
|-------|---------|---------|
| Model | | |
| Android version / API | | |
| ABI (`adb shell getprop ro.product.cpu.abi`) | | |
| Total RAM | | |
| App commit / versionCode | | |
| Date | | |

## 2. Pairing

1. On B, open Devices and create a pairing code.
2. On A, enter the code.
3. Expected: both phones list each other as paired. Reusing the same code on a third device is refused.

| Check | Expected | Result | Notes |
|-------|----------|--------|-------|
| Code shown on B | 8 characters, expires | | |
| A claims code | B listed on A | | |
| B lists A | A listed on B | | |
| Code reuse | refused | | |

## 3. Camera and hand tracking (each phone)

1. Turn Hand Transfer Mode on. Grant the camera permission.
2. Expected: the red camera indicator shows while the camera runs.
3. Show an open hand, then a fist, then remove the hand.
4. Turn the mode off, then put the app in the background with the mode on.

| Check | Expected | Phone A | Phone B |
|-------|----------|---------|---------|
| Camera indicator visible while running | yes | | |
| Open hand recognised | hand seen state | | |
| Fist recognised | grab state | | |
| Hand removed | tracking lost, then cancelled | | |
| Mode off stops camera | indicator gone, camera released | | |
| App backgrounded stops camera | camera released | | |
| Measured FPS (debug overlay) | record number | | |
| Measured inference latency | record number | | |

## 4. Cross-device drop (A to B)

1. Both phones in Hand Transfer Mode, B paired with A.
2. On A, select a photo, make a fist over it to grab it. Expected: holding state, held transfer created and uploaded in the background.
3. Move the hand out of A's frame toward B.
4. Within 8 seconds, close and then open the hand in front of B's camera.
5. Expected: B downloads the photo, the SHA-256 matches, and it appears in B's gallery. A sees the transfer completed.

| Run | Release delay after leaving A (s) | Received on B | SHA-256 match | Time to saved (s) | Notes |
|-----|-----------------------------------|---------------|---------------|-------------------|-------|
| 1 | | | | | |
| 2 | | | | | |
| 3 | | | | | |

## 5. Negative cases

| Case | Steps | Expected | Result |
|------|-------|----------|--------|
| Release after the window | release on B more than 8 s after leaving A | nothing received; transfer later expires | |
| Hand lost while holding on A | hide the hand mid-hold, no release on B | no transfer offered | |
| Release on an unpaired phone C | perform release on C | nothing received | |
| Double release on B | release twice quickly | one photo saved | |
| Mode turned off while holding | toggle off on A | held transfer cancelled | |
| Network off during download | disable Wi-Fi on B mid-download | no partial photo left in gallery | |

## 6. Fallback

1. In Gallery on A, long-press a photo and choose Send without gesture, then pick B.
2. Expected: B receives the photo. The button is labelled as a fallback in English and Uzbek.

| Check | Expected | Result |
|-------|----------|--------|
| Fallback label (en) | Send without gesture | |
| Fallback label (uz) | translated, says it is not the gesture | |
| Photo received on B | yes, SHA-256 match | |

## 7. Low-end device (Samsung Galaxy A3 2017)

The APK ships MediaPipe native code for armeabi-v7a, so the app is expected to install. Hand tracking performance on this device is Unknown. Record it here only from a real run.

| Check | Result |
|-------|--------|
| Installs and launches | |
| Gallery and fallback transfer work | |
| Hand Mode capability shown (supported, degraded, unsupported) | |
| Measured FPS / latency | |
