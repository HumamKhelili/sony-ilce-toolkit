# SonyILCE Toolkit - Current Handoff Document

## 1. Current Status & Commit Anchors
- **Git Branch:** `main`
- **M1 Baseline Commit SHA:** `80ff40c93e025ff1cfa79036949ae5a15a9509ab`
- **Pre-M2 Scan-Fix Commit SHA (Commit 1):** `97de2a6` (`fix(camera): emit state update on device scan completion`)
- **Untracked Working Tree Files:** `.idea/vcs.xml` (ignored for commits)

---

## 2. Validation Matrix
- **Android JVM Unit Tests:** 47 tests passed (Baseline from M1 validation: `M1OrchestratorTest.kt`, `SenserAuthTest.kt` — not re-run in Commit 1).
- **Flutter Unit & Widget Tests:** 6 tests passed (including new `camera_scan_sync_test.dart` verifying initial device scan UI sync).
- **Physical Device & Camera Validation (M1):**
  - **Camera:** Sony Alpha 7R III / ILCE-7RM3 (Firmware 3.10)
  - **Host:** realme C85 Pro (RMX5555), Android 15, USB OTG connection
  - **APK:** `7r3tk.apk` (Size: 17,297,549 bytes, SHA-256: `748C6EE327CAB7154B32217E356929D2F6F70F5CD0C483B79417C6EC55B91E1D`)
  - **Operations Verified:** Bi-directional Mass Storage (`0x054C:0x0BFF`) $\leftrightarrow$ Service Mode (`0x054C:0x0336`), 3-round Senser auth handshake, `sha1Faulty`, 516-byte packet framing, `StartSenser` (`0x43/1/0x37FF/0xD7AA`), and `StopSenser` (`0x43/1/0xC800/0x2855`).

---

## 3. Bundled Payload Status
- **File:** `assets/payloads/demo_native_tab7_ram_en.so`
- **Size:** 469,852 bytes
- **SHA-256:** `2394D4574F3ED5312F97A8CF172FA59BEE29E037800E6F761E2064D042DF6448`
- **Upstream Commit:** `4bbe66beaac543e783c87aacf88e059051230183`
- **Status:** Integrity-checked locally via `ExtensionPayloadManager`. **NOT uploaded, staged, or loaded on hardware.**

---

## 4. Verified Toolchain Versions
- **Flutter SDK:** 3.38.4 (Channel stable, Dart 3.10.3)
- **Android Gradle Plugin (AGP):** 8.11.1
- **Kotlin:** 2.2.20
- **Gradle:** 8.14 (Wrapper distribution `gradle-8.14-all.zip`)
- **Java Compatibility:** JDK 17
- **Test Frameworks:** JUnit 4 (`4.13.2`), `flutter_test`, Flutter Riverpod
- **Android SDK Configuration:** `compileSdk` and `targetSdk` delegate to Flutter SDK settings.

---

## 5. Known Issues & Documentation Drift (Unmodified)
- **Resolved (Commit 1):** Initial "Scan for Devices" UI sync bug resolved by emitting state updates upon `listDevices()` completion. Tested via Flutter unit and widget tests.
- **`requestUsbPermission` Status:** Native `UsbCameraPlugin.kt` implements permission requests, but `requestUsbPermission` is **NOT wired or exposed in Dart's `CameraPlatformChannel`** (since permission requests are handled automatically during device opening/M1 switching).
- **Documentation Drift:**
  - Stale docs (`ARCHITECTURE.md`, `DEVELOPMENT.md`, `DEPENDENCIES.md`, `TESTING.md`) claim Jetpack Compose UI, Navigation 3, Room, and Retrofit, whereas actual implementation is Flutter/Dart with GoRouter and Riverpod.
  - Test attribution in `docs/TESTING.md` refers to legacy filenames.
  - `docs/DEVELOPMENT.md` lists older Kotlin (`2.2.10`) and AGP (`9.5.3`) versions.
  - `docs/DEVELOPMENT_JOURNAL.md:14` claims package rebranding, but native Android manifest/Gradle namespace remains `com.example.myapplication`.
- **Artifacts Mirror:** Root `*.artifact.md` files mirror `.artifacts/b3ba9d89-6f7b-404d-b9c8-236003d6b2ab/`.

---

## 6. Milestone Boundaries & M2 Engineering Constraints
- **M1 (Completed):** Mass Storage $\leftrightarrow$ Service Mode bi-directional round-trip switching.
- **M2 (Next, Strictly Read-Only):**
  - Terminal authentication handshake.
  - Command-channel framing & `PING` format.
  - Read-only inspection commands: camera model/firmware check, dynamic `im.elf` process/PID check, `/tmp_bt` `tmpfs` presence and free space inspection.
  - **Strict Boundaries:** Zero writes, zero memory allocations, zero `/tmp_bt` resizing.
- **M3 (Deferred):** Gated on physical M2 verification, explicit authorization, and validated recovery paths (`/tmp_bt` binary upload, execution helper, `im.elf` RAM staging).
- **Critical Kotlin USB Constraints for M2/M3:**
  - Keep M2/M3 I/O strictly on the existing single-thread USB executor (`m1Executor`).
  - Use bounded per-transfer timeouts + explicit Interface 0 release (do **NOT** call `conn.close()` to interrupt M2 reads, preserving `StopSenser` recovery).
  - Verify exact `0x054C:0x0336` endpoint pair & `maxPacketSize` via upstream PMCA + camera descriptor dump.
  - Maintain `CameraFirmware` state as `unknown` until verified by an explicit camera protocol response.

---

## 7. Immediate Next Step
- Port M2 wire specification from upstream `a7r3-ram-extension-menu` (`mobile/termux/` + `tools/ram_loader/terminal_shell.py` + `tools/vendor/pmca/`), and review licensing requirements (`tools/vendor/pmca/LICENSE-MIT.txt` vs repository GPL-3.0).
