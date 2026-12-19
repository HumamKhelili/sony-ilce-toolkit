# M2 Physical Validation Report — Sony ILCE-7RM3

* **Date:** 2026-12-19
* **Status:** **PASSED (Strictly Read-Only)** — zero camera writes, zero `/tmp_bt` changes, zero ELF loading. **M3 remains deferred.**
* **Branch / Commit:** `main` @ `35409ec` (`feat(m2): add read-only Service Mode terminal probe and physical validation handoff`)
* **Base Commit (Pre-M2):** `23af026404a5134a12a61252ff38c83d28d5a001`
* **M1 Baseline Anchor:** `7r3tk.apk` (`17,297,549` bytes, SHA-256 `748C6EE327CAB7154B32217E356929D2F6F70F5CD0C483B79417C6EC55B91E1D`, built `2026-12-17 16:10:02`)

## Built Release Artifact (M2)

* **Path:** `build/app/outputs/flutter-apk/app-release.apk` (`arm64-v8a`, built with JDK 17)
* **Size:** `17,396,673` bytes (`16.6 MB`)
* **Modified:** `2026-12-19 16:35:51`
* **SHA-256:** `034EB48109D72AECBABD31CE6584BB4F53A041735833ED9AF7E92E547DD3B21D`

## Verified Toolchain

* **Flutter / Dart:** Flutter `3.38.4` / Dart `3.10.3`
* **Android Gradle Plugin / Kotlin / Gradle:** AGP `8.11.1` / Kotlin `2.2.20` / Gradle `8.14`
* **Java:** `17` compatibility (`jdk-17.0.10+7` required locally; Android Studio bundled JBR `25.0.4` fails under Gradle `8.14`)
* **SDK Levels:** `compileSdk` and `targetSdk` delegate to Flutter defaults in `android/app/build.gradle.kts`

## Automated Tests (Not Physical Camera Proof)

* **Android JVM unit tests (`:app:testDebugUnitTest`):** `68/68` passing (`M2SessionManagerTest`, `SenserServiceModeProtocolTest`, `M1OrchestratorTest`, `SenserAuthTest`).
* **Flutter unit & widget tests:** All passing across `test/camera_scan_sync_test.dart`, `test/extension_payload_test.dart`, `test/m2_session_test.dart`, and `test/widget_test.dart` (stale `test/m2_status_widget_test.dart` deleted prior to commit; exact total count to be recorded by CI).
* **`flutter analyze`:** `0` errors, `0` warnings, `0` issues in M2 files; `5` pre-existing `info` lints remain:
  * `lib/features/extensions/presentation/extension_modules_screen.dart` lines `186`, `187`, `194`, `195` (`use_build_context_synchronously`)
  * `test/extension_payload_test.dart` line `1` (`unnecessary_import` for `dart:typed_data`)

## Physical Camera Validation (ILCE-7RM3, USB OTG)

* **USB Device (Service Mode):** `/dev/bus/usb/001/003` (`VID: 0x054C`, `PID: 0x0336`, `ID: 1003`)
* **Host:** Android USB OTG phone (M1 baseline used realme C85 Pro RMX5555, Android 15)
* **Probe #1 (Fresh Terminal):**
  * State: `READY` — `M2 read-only probe passed (ILCE-7RM3, im.elf PID 158).`
  * Terminal: `Opened fresh` (`terminalAlreadyOpen = false`)
  * PING: `OK (PING)`
* **Probe #2 (Idempotency Re-Run):**
  * State: `READY`
  * Terminal: `Already open (reused)` (`terminalAlreadyOpen = true`)
  * PING: `OK (PING)`
* **Recovery (`StopSenser`):**
  * Returned cleanly to normal USB Mass Storage mode (`0x054C:0x0BFF`).
* **Camera Identity & Compatibility:**
  * Model: `ILCE-7RM3 (/version.txt build map)`
  * Build: `37113_08.2019110603`
  * Compatibility / Verification: `compatible` / `Firmware: Verified` (`CameraFirmware.version` kept `'Unknown'` so build string is not misrepresented as marketing version)
  * Observed non-fatal warning: `ProductInfo(1,1): Senser ProductInfo error 128` (fell back cleanly to `/version.txt` build map)
* **Process & Runtime Libraries:**
  * `im.elf`: `PID 158 (default 158) [im.elf]`
  * Core libs: `libc=0x042b8000`, `libdl=0x040e7000`
  * Required libs: `found=6` (`0` missing)
* **Endpoints (Service Mode Interface 0):**
  * `configurationId=1`, `interfaceId=0`, `alternateSetting=0`
  * `ep0In=0x81` (`maxPacketSize=512`), `ep0Out=0x02` (`maxPacketSize=512`)
  * `ep1In=0x83` (`maxPacketSize=512`), `ep1Out=0x04` (`maxPacketSize=512`)
* **`/tmp_bt` Status (Key M3 Constraint):**
  * `mounted=yes, tmpfs=yes, dir=yes`
  * Raw mount entry: `none /tmp_bt tmpfs rw,sync,dirsync,noatime,size=1024k 0 0`
  * Total capacity is `1,024 KiB` (`1,048,576` bytes). Local-only payload `assets/payloads/demo_native_tab7_ram_en.so` is `469,852` bytes (~`459 KiB`), leaving at most `578,724` bytes (~`565 KiB`) before accounting for existing files, helper ELFs, or filesystem overhead.

## Payload Status (Local-Only)

* `assets/payloads/demo_native_tab7_ram_en.so` (`469,852` bytes, SHA-256 `2394D4574F3ED5312F97A8CF172FA59BEE29E037800E6F761E2064D042DF6448`, upstream commit `4bbe66beaac543e783c87aacf88e059051230183`) has **not** been uploaded or loaded into the camera.

## Open Issues & Follow-Ups

1. **Narrow-screen UI truncation:** Device card shows `Disco...` and `Build: 3711...` in `lib/features/camera/presentation/camera_connection_screen.dart`.
2. **Pre-existing lint infos:** 5 `info` diagnostics listed above (non-blocking).
3. **CI setup:** Add `.github/workflows/ci.yml` pinned to JDK 17 and Flutter `3.38.4`.
4. **Initial scan sync field re-check:** Fixed and unit-tested in `test/camera_scan_sync_test.dart`; explicit physical first-tap re-confirmation not logged separately.
5. **Untracked IDE metadata:** `.idea/vcs.xml` remains untracked locally.
6. **Doc drift:** Older architecture/dev docs still describe Compose/Nav3/Room and outdated test names/versions; live code (`Flutter` + `Kotlin`) is authoritative.

## M3 Entry Gate (Deferred)

Before writing any M3 upload/loader code:
1. Review exact upstream M3 reference files (`mobile/termux/m2_deploy.py`, `inject.py`, `keystone.py`, `tools/ram_loader/build_*.py`, and relevant `tools/deploy_ram.py` sections).
2. Decide and explicitly authorize handling of the `1024k` `/tmp_bt` limit (confirm whether any RAM-only remount/resize resets on reboot).
3. Document helper binary provenance, pure-RAM constraints (no `.text` patches, no `dlclose()`), and an explicit abort/recovery procedure.
4. Review GPL-3.0 vs MIT licensing implications (`tools/vendor/pmca/LICENSE-MIT.txt` vs upstream GPL-3.0) before distributing APKs.
