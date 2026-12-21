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
- **Size:** 469,500 bytes
- **SHA-256:** `5CFC25D8917D77E74C11F0E68EDD03676D1D1675D4608FE31B5E3EBFF23CC70A`
- **Upstream Commit:** `14108e6af05f4d2362d2b538cb6fdc114e3b24c3`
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
- Port M2 wire specification from upstream `a7r3-ram-extension-menu` (`mobile/termux/` + `tools/ram_loader/terminal_shell.py` + `tools/vendor/pmca/`), and review licensing requirements (resolved 2026-12-21: repository GPL-3.0 in `LICENSE`, MIT notice in `THIRD_PARTY_NOTICES.md`).

---

## M2 — Authenticated Read-Only Service Mode Probe (PASSED — 2026-12-19)

* **Status:** Physically validated on ILCE-7RM3 (FW 3.10) over USB OTG. Strictly read-only — zero writes, zero `/tmp_bt` changes, zero ELF loading. **M3 remains deferred.**
* **Base Commit:** `23af026404a5134a12a61252ff38c83d28d5a001`
* **Release APK (`arm64-v8a`, JDK 17):** `build/app/outputs/flutter-apk/app-release.apk`
  * Size: `17,396,673` bytes (`16.6 MB`)
  * Built: `2026-12-19 16:35:51`
  * SHA-256: `034EB48109D72AECBABD31CE6584BB4F53A041735833ED9AF7E92E547DD3B21D`
* **Automated Verification:**
  * Android JVM unit tests (`:app:testDebugUnitTest`): 68/68 passing.
  * Flutter tests (`camera_scan_sync_test.dart`, `extension_payload_test.dart`, `m2_session_test.dart`, `widget_test.dart`): all passing (stale `test/m2_status_widget_test.dart` removed).
  * `flutter analyze`: 0 errors, 0 warnings, 0 issues in M2 files (5 pre-existing `info` lints untouched).
* **Physical Camera Results (ILCE-7RM3, `/dev/bus/usb/001/003`, `0x054C:0x0336`):**
  * **Probe #1 (fresh):** `READY` — `Terminal: Opened fresh`, `PING: OK (PING)`.
  * **Probe #2 (idempotency):** `READY` — `Terminal: Already open (reused)`, `PING: OK (PING)`.
  * **Recovery (`StopSenser`):** Returned cleanly to normal USB Mass Storage (`0x054C:0x0BFF`).
  * **Model / Build:** `ILCE-7RM3 (/version.txt build map)` / `37113_08.2019110603` (`compatible`, `Firmware: Verified`). Non-fatal warning: `ProductInfo(1,1): Senser ProductInfo error 128` (fallback succeeded).
  * **Process & Libs:** `im.elf` `PID 158 (default 158) [im.elf]`, `libc=0x042b8000`, `libdl=0x040e7000`, required libs `found=6` (0 missing).
  * **Endpoints:** `config=1, interface=0, alt=0, ep0In=0x81 (512), ep0Out=0x02 (512), ep1In=0x83 (512), ep1Out=0x04 (512)`.
  * **`/tmp_bt` (M3 constraint):** `mounted=yes, tmpfs=yes, dir=yes` — `none /tmp_bt tmpfs rw,sync,dirsync,noatime,size=1024k 0 0` (~1,024 KB total; `demo_native_tab7_ram_en.so` is `469,500` bytes, leaving ~565.5 KiB headroom; was `469,852` bytes at M2 validation).
* **Minor Follow-Up (Non-Blocking):** Narrow-screen truncation on the device card (`Disco...` button and `Build: 3711...` chip in `camera_connection_screen.dart`).

## M3 Design Status (Superseded by PR 1-PR 3 Status Below)
- **Design & Safety Spec:** `docs/M3_DESIGN_AND_SAFETY.md` (PR 1-PR 3 offline JVM implemented at `f5f2414`; USB transport wiring, UI modal, and physical camera validation pending; `NotImplementedInjectionService` unchanged).
- **Upstream blockers resolved:** `tools/ram_loader/__init__.py`, `tools/vendor/pmca/platform/backend/senser.py`, and `tools/vendor/pmca/usb/sony.py` verified (`ep=0` `FileControl` `0xFF01`, shared `sequence` counter, `DEFAULT_ENTRY = 0x10100`, 256 B `ELF32` header).
- **Explicitly excluded from M3 v1:** Kernel modules (`a7r3_fl4.ko`, `a7r3_lut_probe.ko`, etc.) and optional dual-HUD payload (`gen_dual_hud_payload.py`).
- **M3 gates (resolved 2026-12-21):** Golden vectors captured locally (see below) and GPL-3.0 / MIT licensing resolved (`LICENSE` + `THIRD_PARTY_NOTICES.md`).

## M3 Golden Vectors & Patch Map (Offline Verified)
- Upstream HEAD: `Kevin2651486613/a7r3-ram-extension-menu @ 14108e6af05f4d2362d2b538cb6fdc114e3b24c3` (Python 3.14.2 + desktop `keystone`).
- 15/15 golden vectors captured locally (32,652 B) and now committed at `android/app/src/test/resources/m3_golden_vectors.json` (licensing resolved 2026-12-21).
- Verified `wrap_arm_elf` (`<HHIIIIIHHHHHH` @ offset 16, `DEFAULT_ENTRY = 0x10100`), Senser `FileControl` (`0xFF01`) `4 - (len % 4)` NUL padding & shared `sequence`, `show_hex`/`mem_writer` PID bounds (`10..32767` constant length), ARMv7 `movw` `imm4` byte `+2` encoding, unconditional `.ltorg` slots for all `remote_svc_*` args, and exact offsets across all 7 templates (no dynamic resizing; `nr` kept fixed per template).
- **Licensing gate (resolved 2026-12-21):** Repository licensed under **GPL-3.0** (`LICENSE`), with verbatim `Sony-PMCA-RE` MIT notice and `a7r3-ram-extension-menu` / fork (`https://github.com/HumamKhelili/a7r3-ram-extension-menu/`) source provenance in `THIRD_PARTY_NOTICES.md`. Unblocked to commit `Arm32ElfBuilder.kt` and golden-vector fixtures.

## M3 Implementation Status (PR 1–PR 3 — Offline JVM Verified)

* **Updated:** 2026-12-21
* **Branch / HEAD:** `feat/m3-pr3-orchestrator` @ `f5f2414` (`feat(m3): add M3Orchestrator state machine and fix Senser payload framing`) — local commit, not yet pushed to `origin`.
* **Prior M3 Base:** `f9ad484` (`feat/m3-pr1-validation`, `feat/m3-pr2-elf-builder` — `Arm32ElfBuilder.kt`, `SenserFileTransfer.kt`, `M3GoldenVectorsTest.kt`).
* **Physical Status:** **NOT physically validated on camera.** Zero USB transport wiring (`AndroidM3Transport`), zero UI confirmation modal, and `NotImplementedInjectionService` remains the default Dart safety stub.

### Files Committed in PR 3 (`f5f2414`, 5 files, `+1,329 / -16`; `.idea/vcs.xml` left untracked)
* `android/app/src/main/kotlin/com/example/myapplication/camera/Arm32ElfBuilder.kt` (`+45`)
* `android/app/src/main/kotlin/com/example/myapplication/camera/M3Validation.kt` (`+121 / -16`)
* `android/app/src/main/kotlin/com/example/myapplication/camera/M3Orchestrator.kt` (`+665`, new)
* `android/app/src/test/kotlin/com/example/myapplication/M3GoldenVectorsTest.kt` (`+75`)
* `android/app/src/test/kotlin/com/example/myapplication/M3OrchestratorTest.kt` (`+439`, new)

### Key Technical Decisions & Fixes Recorded
* **Senser framing boundary fixed:** `SenserServiceModeProtocol.sendSenserPacket(pFunc, data)` already prepends the 12-byte `SenserPacketHeader`. `M3Orchestrator` now sends headerless `frame.payload` (not `frame.toWireBytes()`), enforces `frame.payload.size <= M3Validation.MAX_SENSER_FRAME_BYTES`, requires `M3Transport.sendSenserPacket` to return `responseCode: Int`, and verifies `response == 1` + sequence via `SenserFileTransfer.verifyWriteResponseHeader(...)`.
* **`remote_svc` offsets & guards verified offline:** Decoded `m3_golden_vectors.json` confirms `mmap2` (`1345` B, `nr=192`, `svc @ 0x4E4`), `cacheflush` (`1309` B, `nr=0xf0002`, `svc @ 0x4CC`), and `munmap` (`1297` B, `nr=91`, `svc @ 0x4C4`). Added exact round-trip, mutation, 61-byte trailer preservation, and arg-count guard checks to `M3GoldenVectorsTest.kt`.
* **Flutter Gradle JUnit XML path:** Test reports are emitted to `build\app\test-results\testDebugUnitTest` (not `android\app\build\test-results\testDebugUnitTest`).

### Verification Matrix (Strict Tier Separation)
* **Android JVM Unit Tests (JDK 17, M3 classes only on `f5f2414`):** `31/31` passed (`BUILD SUCCESSFUL in 20s`, 0 failures, 0 errors, 0 skipped):
  * `com.example.myapplication.M3GoldenVectorsTest`: `5/5` (`0.21s`)
  * `com.example.myapplication.M3OrchestratorTest`: `14/14` (`0.377s`)
  * `com.example.myapplication.M3ValidationTest`: `12/12` (`0.092s`)
* **Not yet re-run on `f5f2414`:** M1/M2 JVM classes (`M1OrchestratorTest`, `SenserAuthTest`, `M2SessionManagerTest`, `SenserServiceModeProtocolTest`), `flutter test`, `flutter analyze`, APK build, `RMX5555` device check.
* **Physical Camera (`ILCE-7RM3` fw `3.10`):** Not tested for M3.

### Next Step (PR 4 — `AndroidM3Transport` & Plugin Wiring)
* Add `fun currentSequence(): Int = sequence` to `SenserServiceModeProtocol.kt` and preserve sequence continuity from M2 to M3 within the same `UsbDeviceConnection` (resetting on detach or new connection handle), since `M2SessionManager.runM2Probe()` currently drops its local `protocol` instance at exit.
* Package runtime ARM32 template assets (currently only in `android/app/src/test/resources/m3_golden_vectors.json`) for `AndroidM3ElfTemplateProvider`.
* Implement `AndroidM3Transport` reusing `AndroidSenserModeTransport` (keeping `connection.close()` out of `release()` so `StopSenser` stays usable) on the existing single-thread USB executor with mutual exclusion alongside M1/M2.
* Keep `NotImplementedInjectionService` unchanged and require an explicit confirmation modal for `/tmp_bt` remount (`16M`) + wake lock prior to any physical M3 run.
