# OfflineRadar 3.0.0 — Android Offline Nearby Sharing

OfflineRadar is an Android application project built with Kotlin, Jetpack Compose, Room, and Google Nearby Connections. It is designed for nearby, device-to-device communication without using a cloud chat server.

> **Important:** “Offline” here means the app's peer-to-peer data transfer is intended to work without mobile data or Wi-Fi internet. Google Play services must still be available on supported Android devices. Actual discovery and transfer behavior must be tested on the target phones.

## Included in this project

- Radar screen backed by real Nearby Connections discoveries (no fabricated demo peers).
- Host/advertise and scan/discover flows using the `P2P_CLUSTER` strategy.
- Room database for local messages, discovered peers, and transfer chunk metadata.
- Text messages with a local retry queue for disconnected peers.
- Direct Nearby file payload sending, transfer progress tracking, and local receiving/saving for common media and document types.
- Image preparation, video copy/preparation, and voice-note recording/playback.
- Safer disk-backed 256 KB chunk helper with SHA-256 validation and chunk metadata persistence.
- Dark/light theme, app icon resources, and responsive Compose screens.
- Unit tests for mesh packet de-duplication and TTL behavior.

## Important implementation boundaries

The 256 KB `FileChunkManager` is a hardened helper, but the current live Nearby file-send path uses Nearby's native file payload API. The chunk helper is **not yet wired into the live network protocol**, so interrupted large-file transfers are not guaranteed to resume from the last received chunk. Text retry is implemented separately.

Multi-hop relay currently applies to text packets only; file payloads are direct peer-to-peer transfers. End-to-end encryption and authenticated peer identity/key exchange are not implemented in this build. Do not use this build for sensitive or confidential data.

## Requirements

- Android Studio with Android Gradle Plugin 8.5.2 support.
- JDK 17.
- Android SDK 34.
- Two or more Android devices with Google Play services for Nearby Connections testing.

## Open and build

1. Extract the ZIP.
2. Open the `OfflineRadar` folder in Android Studio.
3. Allow Android Studio to sync Gradle dependencies.
4. If Android Studio reports that the Gradle wrapper JAR is missing, regenerate the wrapper from a machine with Gradle installed by running `gradle wrapper --gradle-version 8.7` in the project root, then sync again.
5. Build with **Build → Make Project** or **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
6. Install the APK on at least two supported Android phones.
7. Grant nearby/Bluetooth/location and notification permissions when requested. Turn on Wi-Fi and Bluetooth on both phones. One phone advertises/hosts; the other scans and connects.

## Manual test checklist

- [ ] App opens without crashing on each target Android version.
- [ ] Two phones discover one another with the app open.
- [ ] Connection succeeds in both directions.
- [ ] Text messages appear on the receiving phone and remain in local history after restart.
- [ ] Images, videos, voice notes, and a document transfer to the other phone.
- [ ] Transfer progress reaches completion and received files appear in the Files tab.
- [ ] Disconnect/reconnect behavior and pending text retry work as expected.
- [ ] Permission denial does not crash the app; enable permissions and retry.

## Privacy and storage

Messages and received files are stored in the app's private internal storage/Room database. Uninstalling the app or clearing its storage removes this local data. No cloud backup or remote server is configured by this project.
