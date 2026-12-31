# SonyILCE Toolkit - Current Handoff Document

## 1. Current Status & Commit Anchors

- **Active Git Branch:** `feat/a7r3-v3.6.2-support`
- **Latest Application/Test Commit:** `33e16e10c35c99a29a9f252e79fbe98917d46c47` — completed migration to the single physically validated v3.6.3 Full payload, including the final native registry-test import correction. `fdebfd4` was the interrupted migration attempt; subsequent commits complete the native defaults, registry/test cleanup, Flutter catalogue alignment, and regression fixes.
- **CI for current code commit:** [Run #52961619009](https://github.com/HumamKhelili/sony-ilce-toolkit/actions/runs/52961619009) is running on `33e16e1`. The earlier successful baseline [run #52879877159](https://github.com/HumamKhelili/sony-ilce-toolkit/actions/runs/52879877159) on `9bf7fe4` predates the v3.6.3 default-payload migration and is not verification of this code.
- **Automated Verification:** Flutter dependency resolution passed; Flutter static analysis passed with 0 errors / 0 warnings / 5 informational lints; Flutter tests passed; Android JVM tests **123/123 passed** (0 failures, 0 errors, 0 skipped); arm64 release APK built and uploaded. Full details: [M3.6 Implementation Journal, Entry 4](docs/M3.6_IMPLEMENTATION_JOURNAL.md).
- **CI Wrapper Bootstrap Fix:** `c9d49d5ed477636cd1a00266b265325af7ed369` bootstraps Gradle 8.14 in an isolated minimal project, avoiding Android app configuration and incidental SDK/NDK setup during wrapper generation. The subsequent full Android test and release build both completed successfully.
- **M3 State Test Correction:** `9bf7fe48af8eb66a320e58a538017a7cb4f915ef` renamed the stale 18-state test and added the already-implemented `LOADING_KERNEL_MODULE` state, bringing the assertion to the actual 19-state model.
- **Previous successful arm64 release artifact (pre-v3.6.3 default migration):** [`app-release-arm64`](https://github.com/HumamKhelili/sony-ilce-toolkit/actions/runs/52879877159/artifacts/18294252851) — `app-release.apk`, 24,277,078 bytes, SHA-256 `c5f78d319d57343610f9f0da7768ed7f91d4e1a4a1c004f6893d33858ca4de5c`. This is a historical CI artifact, not a build of the current v3.6.3-only registry.
- **Previous-baseline Android Test Reports:** [`android-unit-test-reports`](https://github.com/HumamKhelili/sony-ilce-toolkit/actions/runs/52879877159/artifacts/18293414931) — XML + HTML reports for the 123 passing JVM tests on the pre-migration baseline.
- **USB Operation-Slot Fix:** `f94cd56af37f5bc6f2ee643fabcbd6c200e49047` moves `acquireUsbOperationSlot(result)` in `UsbCameraPlugin.startM3Deploy` until after optional kernel-module / LUT / Dual HUD asset preflight and `M3DeployConfig` construction. Preflight exceptions therefore cannot leak `usbOpBusy`; `submitUsbTask` retains the normal release responsibility.
- **Pinned Upstream Reference:** `Kevin2651486613/a7r3-ram-extension-menu` **v3.6.3** @ `0579468d6981087d11c5e4468d4e129fd9177eb4`.
- **Full Flavor Decision & Physical Validation:** Upstream v3.6.3 `demo_native_tab7_ram.so` (**1,113,712 B**; SHA-256 `0186e5f591df13bed4ce9fbe82b039d9ed372ad414b77ac7939078fce9114f98`) is the only active native catalogue entry (`v363_full`) and has been **physically validated on target camera hardware (Sony ILCE-7RM3 FW 3.10)**. The legacy 469.5 KB payload is retired from the active registry.

### M3.6 Phase Status

- [x] **Phase 1 — Asset adoption and verification:** upstream v3.6.3 Full payload, its pinned integrity metadata, supporting assets, and provenance recorded in Journal Entry 1.
- [x] **Phase 2 — Native registry and transport:** `M3PayloadRegistry.kt` is authoritative for payload IDs, release-set pairing, sizes/hashes, and supporting assets; bounded logical multi-chunk upload is implemented while the Senser per-chunk wire limit remains 1 MiB. See Journal Entry 2.
- [x] **Phase 3 — Flutter-to-Kotlin selection plumbing:** native catalogue exposed read-only; selected `payloadId` forwarded through `CameraPlatformChannel.startM3Deploy`; notifier loads catalogue, validates selections, freezes selection during deployment, and forwards the immutable ID. Flutter tests cover catalogue loading and forwarding.
- [ ] **Phase 4 — Streamlined selection and disclosure UI:** **NEXT**.
- [ ] **Phase 5 — Expanded automated regression:** verify the completed selection/disclosure/deploy UI, safety gates, state behavior, and build outputs.
- [x] **Phase 6 — Physical ILCE-7RM3 validation:** **PASSED** — upstream v3.6.3 Full payload (`demo_native_tab7_ram.so`, 1,113,712 B) multi-chunk deployment physically validated on ILCE-7RM3 hardware.

### Next Phase — Phase 4: Connect → Choose Flavor → Disclosure → Deploy

Implement the UI in `lib/features/camera/presentation/camera_connection_screen.dart`, using the existing provider/notifier plumbing and the native catalogue as the sole source of available options.

**Current catalogue reality:**
- `v363_full` — **Full (v3.6.3)**, 1,113,712 B, multi-chunk, **physically validated on target hardware (ILCE-7RM3 FW 3.10)**. This is the sole registered and default payload.

The legacy `legacy_en` payload is retired and must not appear as a selectable or fallback option. Do not render Lite / Video / Photo as selectable options until each flavor has its own registered native metadata, integrity checks, and deployment wiring.

**Required user flow:**
1. Connect camera and reach the existing M2-ready / PING-OK state.
2. Choose an available catalogue flavor. Display native-supplied name, description/features, release version, byte size, integrity/validation status, transport mode, compatibility, and kernel-module availability/requirements. Do not infer features from a friendly label.
3. Present one clear disclosure/authorization agreement for the exact selected `payloadId` and release set, describing the RAM-injection operations, exact payload and supporting assets involved, optional kernel-module behavior if enabled, and recovery expectations (including the required battery-pull/power-cycle behavior where applicable).
4. Enable Deploy only after explicit confirmation for **this run**. A flavor selection, camera connection, app launch, or readiness detection must never trigger deployment.

**Safety and state invariants:**
- Native registry remains authoritative; UI-supplied paths, sizes, hashes, or shell commands are never deployment authority.
- Selection may be remembered as a convenience, but consent must never be persisted; require fresh disclosure confirmation every run.
- Freeze the selected payload ID/configuration during deployment; preserve current busy/USB serialization, cancellation lock, sticky poison/reboot-required state, and recovery access.
- Unknown IDs, incompatible release-set/supporting-asset combinations, missing/corrupt assets, and validation failures must fail closed with explainable errors.
- Keep optional kernel-module loading off unless the user explicitly enables it and accepts the corresponding disclosure; never silently pair assets across release sets.

**Phase 4 exit criteria:**
- User can connect, select an actually registered flavor, review the exact disclosure, explicitly authorize, and deploy.
- Selection alone never calls deploy; fresh confirmation is required for every deployment.
- UI reflects native catalogue metadata and validation status accurately; no fabricated flavor options.
- Double-tap / duplicate deploy protection and immutable in-flight selection are preserved.

**After Phase 4:** Phase 5 adds/extends Flutter UI tests and regression coverage for catalogue states, selection, disclosure content, fresh per-run consent, deploy gating, and duplicate taps; rerun full CI. Phase 6 physical validation of the v3.6.3 Full userspace payload is already **PASSED**. Any additional physical validation of optional kernel-module or supporting-asset behavior is tracked separately and must not be inferred from the Full `.so` validation.

### Physical Validation Boundary

The `v363_full` userspace payload (1,113,712 B) and its two-chunk Senser transfer, RAM staging, `im.elf` loading, and live LCD rendering are **physically validated** on ILCE-7RM3 FW 3.10. The validation does not establish optional kernel-module insertion or LUT/supporting-asset behavior. CI success proves build/test/package correctness only; hardware validation remains separate from CI evidence. See `docs/M3_PHYSICAL_VALIDATION.md` and Journal Entries 5–6.

### M3.6 Documentation

- `docs/M3.6_MULTI_PAYLOAD_IMPLEMENTATION_PLAN.md`
- `docs/M3.6_PHASE0_FINDINGS.md`
- `docs/M3.6_IMPLEMENTATION_JOURNAL.md`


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

## 3. Bundled Payload & Upstream v3.6.3 Asset Status
- **Upstream Release:** `Kevin2651486613/a7r3-ram-extension-menu` **v3.6.3** (`0579468d6981087d11c5e4468d4e129fd9177eb4`)
- **Bundled Payloads & Prebuilt Libraries (`assets/payloads/`):**
  - `demo_native_tab7_ram.so` (Full): **1,113,712 B**, SHA-256 `0186e5f591df13bed4ce9fbe82b039d9ed372ad414b77ac7939078fce9114f98`
  - `PLUGIN_LITE.SO` (Lite): **679,180 B**, SHA-256 `bd066dd41854e7c385f6b53705b7931b809c66dbf5879f56d72daf969ad55950`
  - `PLUGIN_PHOTO.SO` (Photo): **974,320 B**, SHA-256 `f23548bde96799da2ff80e3a3be9c0e171d11beaaaefbefab1d72534d2144783`
  - `PLUGIN_VIDEO.SO` (Video): **759,528 B**, SHA-256 `c966f6d5b4ae001dd5fbc5bb32a40fcb12b814cb063b51ed78d7afc42cce24af`
  - `a7r3_loader_preload.so`: **13,776 B**, SHA-256 `bdc0cf60c7b85d07c12e551f2ba77e5b4c2486701d29fc65025edeb64f4d99b4`
- **Kernel Modules (`assets/payloads/`):**
  - `a7r3_fl4.ko` (Main Flash): **51,088 B**, SHA-256 `9338ea669d66ce34132180009c6f2b6cc752115624c1bb97aebc70bc01565513`
  - `a7r3_dma.ko` (DMA Helper): **10,512 B**, SHA-256 `509616becf13c3ae17f609e8c7899ee8a5f1294f5874c44f1288e6bce4e61840`
  - `a7r3_lut_probe.ko` (LUT Probe): **7,824 B**, SHA-256 `e294272203c48df4db0fd8b8636350725b2db7f27209726fccb37a8169ddcd79`
- **Supporting Assets & Look Tables (`assets/payloads/`):**
  - `default-18.bin`: **38,832 B**, SHA-256 `10324993f97fbacf9772739eb8afb8ac84bbd7f244bb5510ac8b588d3d13484f`
  - `dual_hud_payload.bin`: **2,392 B**, SHA-256 `9f3218d5231a5b78fa5cfb8976db480b2527e5e919cf2d6ae4ae13b064ec4bc1`
  - `a7r3-log-rec709.zplook`: **18,256 B**, SHA-256 `3a8123155be4db52a06dea03e0f625c84a107ab94feac59ca5c4038ecc3b9eaa`
- **Status:** Integrated into Flutter asset bundle (`assets/payloads/`) and integrity-checked locally. Native registry updated to support v3.6.3 release set.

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
- Begin **M3.6 Phase 4 — Streamlined selection and disclosure UI** in `lib/features/camera/presentation/camera_connection_screen.dart`. Use the sole current native catalogue entry (`v363_full`) and implement the explicit per-run disclosure gate before Deploy. Keep selection-only actions non-deploying and require fresh authorization for every run. Follow the Phase 4 checklist in Section 1 and `docs/M3.6_MULTI_PAYLOAD_IMPLEMENTATION_PLAN.md`.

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

## M3 Design Status (Superseded by M3 Physical Validation Status Below)
- **Design & Safety Spec:** `docs/M3_DESIGN_AND_SAFETY.md` (M3 v1 pure-RAM **physically validated** on `ILCE-7RM3` fw `3.10` on `2026-12-23`; see `docs/M3_PHYSICAL_VALIDATION.md`. `NotImplementedInjectionService` unchanged).
- **Upstream blockers resolved:** `tools/ram_loader/__init__.py`, `tools/vendor/pmca/platform/backend/senser.py`, and `tools/vendor/pmca/usb/sony.py` verified (`ep=0` `FileControl` `0xFF01`, shared `sequence` counter, `DEFAULT_ENTRY = 0x10100`, 256 B `ELF32` header).
- **Explicitly excluded from M3 v1:** Kernel modules (`a7r3_fl4.ko`, `a7r3_lut_probe.ko`, etc.) and optional dual-HUD payload (`gen_dual_hud_payload.py`).
- **M3 gates (resolved 2026-12-21):** Golden vectors captured locally (see below) and GPL-3.0 / MIT licensing resolved (`LICENSE` + `THIRD_PARTY_NOTICES.md`).

## M3 Golden Vectors & Patch Map (Offline Verified)
- Upstream HEAD: `Kevin2651486613/a7r3-ram-extension-menu @ 14108e6af05f4d2362d2b538cb6fdc114e3b24c3` (Python 3.14.2 + desktop `keystone`).
- 15/15 golden vectors captured locally (32,652 B) and now committed at `android/app/src/test/resources/m3_golden_vectors.json` (licensing resolved 2026-12-21).
- Verified `wrap_arm_elf` (`<HHIIIIIHHHHHH` @ offset 16, `DEFAULT_ENTRY = 0x10100`), Senser `FileControl` (`0xFF01`) `4 - (len % 4)` NUL padding & shared `sequence`, `show_hex`/`mem_writer` PID bounds (`10..32767` constant length), ARMv7 `movw` `imm4` byte `+2` encoding, unconditional `.ltorg` slots for all `remote_svc_*` args, and exact offsets across all 7 templates (no dynamic resizing; `nr` kept fixed per template).
- **Licensing gate (resolved 2026-12-21):** Repository licensed under **GPL-3.0** (`LICENSE`), with verbatim `Sony-PMCA-RE` MIT notice and `a7r3-ram-extension-menu` / fork (`https://github.com/HumamKhelili/a7r3-ram-extension-menu/`) source provenance in `THIRD_PARTY_NOTICES.md`. Unblocked to commit `Arm32ElfBuilder.kt` and golden-vector fixtures.

## M3 Implementation Status (PR 1–PR 5 + Physical M3 v1 Validation PASSED)

* **Updated:** 2026-12-23
* **Branch / Base HEAD:** `feat/m3-pr5-ui-channel` @ `460ef10` (plus the 8 runtime/test fixes commit and `docs/M3_PHYSICAL_VALIDATION.md` commit pushed to `origin/feat/m3-pr5-ui-channel`).
* **Prior M3 Commits:** `460ef10` (PR 5 docs), `9c363ce` (PR 5 `M3SessionManager`, MethodChannel wiring, confirmation modal, tests), `5576652` (PR 4 docs), `81ecfd0` (PR 4 `AndroidM3Transport`, `SenserSequenceStore`, 7 runtime `.bin` templates totaling `7,971` B under `android/app/src/main/assets/m3_templates/`), `8708bb6` (PR 3 docs), `f5f2414` (PR 3 `M3Orchestrator` + Senser framing fix), `f9ad484` (PR 1 & PR 2 `Arm32ElfBuilder.kt`, `SenserFileTransfer.kt`, `M3GoldenVectorsTest.kt`), `45e2add` (PR 1 `M3Validation.kt`, `M3State`).
* **Physical Status:** **PASSED (Userspace Pure-RAM v1)** on Sony `ILCE-7RM3` fw `3.10` + `RMX5555` (`app-debug.apk`, `75,502,314` B, SHA-256 `4117DC6A0A3F3F609956D5A64119C6DEF5A24ADC930115B7117B5C36380F349E`). `M3_LOADED` in `3.08 s` (`469,540/469,540` B in `29` chunks, PID `158`, handle `0x204090`, `SDK_TAB7_ALIVE`, `Extension Menu` rendered live in English on LCD). **Battery pull** clears the menu (power switch OFF/ON does not). Full record: `docs/M3_PHYSICAL_VALIDATION.md`. `NotImplementedInjectionService` remains untouched as the Dart safety stub.

### Files Committed in PR 5 (`9c363ce`, 11 files, `+1,712 / -27`; `.idea/vcs.xml` and `docs/pr5f.ps1` left untracked; `docs/pr5.ps1` deleted)
* Modified: `M3Orchestrator.kt`, `UsbCameraPlugin.kt`, `lib/core/channel/camera_platform_channel.dart`, `lib/features/camera/presentation/camera_connection_screen.dart`, `lib/features/camera/presentation/camera_provider.dart`, `test/camera_scan_sync_test.dart`, `test/m2_session_test.dart`
* Added: `M3SessionManager.kt`, `M3SessionManagerTest.kt`, `lib/features/camera/domain/m3_session_status.dart`, `test/m3_session_test.dart`

### Key Technical Decisions Recorded in PR 4–PR 5
* **Shared Senser `sequence` continuity & `release()` safety (PR 4):** `SenserSequenceStore` tracks `protocol.currentSequence()` by `WeakReference<Any>` identity (`===`) and resets on `M1State.NORMAL_USB_MODE_READY`, `closeUsbDevice`, `ACTION_USB_DEVICE_DETACHED`, and `dispose()`. `ProtocolM3Transport.release()` never calls `connection.close()`. `AndroidM3ElfTemplateProvider` allowlists the 7 templates (`show_hex_pid158.bin`, `mem_writer_pid158.bin`, `remote_svc_mmap2_pid158.bin`, `remote_svc_cacheflush_pid158.bin`, `remote_svc_munmap_pid158.bin`, `dlopen_stub_slot1.bin`, `remote_dlopen_pid158.bin`) and returns `.copyOf()` buffers.
* **Atomic pre-ptrace cancellation lock (PR 5):** `M3Orchestrator.transition(next, checkBefore)` keeps a single `stateRef.set(next)` and runs `beforeStage(next)` strictly on the 6 pre-ptrace states (`VALIDATING_LOCAL_SO` through `ALLOCATING_STUB_PAGE`), locking out cancellation before ptrace execution. `finally` runs `CLEANING_STUB_PAGE` and restores `terminalState` only when not poisoned.
* **Sticky poison & honest `M3_LOADED` retention (PR 5):** `M3SessionManager.isPoisonedRebootRequired` ORs orchestrator and snapshot flags; `onUsbDisconnectedOrNormalMode(...)` retains `POISONED_REBOOT_REQUIRED` (`munmapSkipped = true`, `cancelAllowed = false`) across disconnect, `0x0BFF`, and `closeUsbDevice`. `UsbCameraPlugin` gates `startM3Deploy` on `userConfirmedMutations == true` (`CONFIRMATION_REQUIRED`), `!isPoisonedRebootRequired`, and `acquireUsbOperationSlot()` (`M3_ALREADY_IN_PROGRESS`), and loads `assets/payloads/demo_native_tab7_ram_en.so` (declared in `pubspec.yaml:24-25`) via `FlutterInjector`.
* **Recovery accessibility & pre-commit hygiene (PR 5):** `Return to Normal USB Mode` (`StopSenser` / `0x0BFF`) stays gated on `!anyRunning && isConnectedService` so recovery remains reachable while poisoned. Fixed double-encoded UTF-8 mojibake (5 bullets, 2 em dashes) in `camera_connection_screen.dart` (strict UTF-8 check passed across all 11 files) and tightened `FakeM3Transport` in `M3SessionManagerTest.kt` (strict `0xFF01` FileControl framing validation, no duplicate `chmod` branch, no hardcoded MD5 fallback).

### Verification Matrix (Strict Tier Separation)
* **Android JVM Unit Tests (JDK 17, full suite on `9c363ce` tree):** `112/112` passed (`BUILD SUCCESSFUL in 2m 6s`, 0 failures, 0 errors, 0 skipped; JUnit XML under `build\app\test-results\testDebugUnitTest`):
  * M3 & PR 4/5 (`44/44`): `AndroidM3TransportTest` (`5/5`), `M3GoldenVectorsTest` (`5/5`), `M3OrchestratorTest` (`14/14`), `M3SessionManagerTest` (`8/8`), `M3ValidationTest` (`12/12`)
  * M1/M2 regression (`68/68`): `M1OrchestratorTest` (`25/25`), `SenserAuthTest` (`22/22`), `SenserServiceModeProtocolTest` (`15/15`), `M2SessionManagerTest` (`6/6`)
* **Flutter Tests (`9c363ce` tree):** `14/14` passed (`camera_scan_sync_test.dart`, `extension_payload_test.dart`, `m2_session_test.dart`, `m3_session_test.dart`, `widget_test.dart`).
* **Flutter Analyze (`9c363ce` tree):** `0` errors, `0` warnings; `5` pre-existing `info` lints untouched (`extension_modules_screen.dart:186-195` `use_build_context_synchronously`, `test/extension_payload_test.dart:1` `unnecessary_import`).
* **Not yet run on `9c363ce`:** Debug/release APK build & install (asset bundling check for `.so` + 7 `.bin` templates), `RMX5555` device smoke test.
* **Physical Camera (`ILCE-7RM3` fw `3.10`):** M3 not tested.

### Physical M3 v1 Fixes Committed Alongside Validation Report (8 files)
* **USB `usbfs` 16 KiB chunking:** `M2SessionManager.kt` (`MAX_USBFS_BULK_BYTES = 16_384`, `writeBulkChunked`, capped `bulkReadCommand`) + `AndroidBulkWriteChunkingTest.kt` (`108` lines).
* **BusyBox `df` absence fallback:** `M3Validation.kt` (`isDfUnavailable`, `verifyTmpfsMountAndCapacity`), `M3Orchestrator.kt` (`df -k /tmp_bt 2>&1 || /bin/busybox df -k /tmp_bt 2>&1 || true`), and `M3ValidationTest.kt` (+2 tests).
* **EventChannel & device refresh:** `camera_event_channel.dart` (`_cachedStream`), `camera_provider.dart` (`unawaited` + `usbDeviceAttached`/`usbDeviceDetached` refresh).
* **Diagnostics:** `UsbCameraPlugin.kt` + `M2SessionManager.kt` `M2TRACE` logging.

### Latest Automated Verification (Current Working Tree)
* **Android JVM Unit Tests (JDK 17):** `119/119` passed (`0` failures, `0` errors, `0` skipped) (`AndroidM3TransportTest` (`5/5`), `AndroidBulkWriteChunkingTest` (`5/5`), `M2SessionManagerTest` (`6/6`), `SenserServiceModeProtocolTest` (`15/15`), `M1OrchestratorTest` (`25/25`), `M3GoldenVectorsTest` (`5/5`), `M3OrchestratorTest` (`14/14`), `M3SessionManagerTest` (`8/8`), `M3ValidationTest` (`14/14`), `SenserAuthTest` (`22/22`))
* **Flutter Tests:** 00:14 +14: All tests passed!
* **Flutter Analyze:** `0` errors, `0` warnings, `5` info (5 issues found. (ran in 10.8s))

### Open Coverage Gaps & Next Steps
* **Immediate follow-up fix (then re-test on camera):** Force fresh M2 auth (eliminating the `15.4 s` `verifyEchoPing` stall on closed terminals), clean up nested `probeEchoPing`/`verifyEchoPing` trace wrappers, and fix misleading `execution error` task tags in `UsbCameraPlugin.submitUsbTask`.
* **Re-test checklist:** Cold `0x0BFF -> 0x0336 -> M2 -> M3` single-session chain, post-`M3_LOADED` `StopSenser` (`0x0336 -> 0x0BFF`), fresh M2 probe after battery pull confirming `/tmp_bt` reset to `1024k`, and optional second-slot load (`addon_ram_2.so`).
* **M3.5 (planned after auth fix re-test):** Evaluate kernel-module loading (`a7r3_fl4.ko` + `default-18.bin`) for full injection features behind explicit user authorization and verified recovery design.

* **2026-12-23 Physical Run (`7r3app-arm64-v8a-release.apk`, 17,417,515 B, SHA-256 `1565DEE3...`):** Verified M2 (`17.196 s`, `ProductInfo` 128 fallback -> `/version.txt`, `im.elf` PID `158`) -> M3 (`2.057 s`, `469,540/469,540 B` in 29 chunks, `M3_LOADED`) -> post-`M3_LOADED` `StopSenser` (`0x0336` detached in 9 ms, `0x0BFF` MSC returned in 1.390 s, M2 `IDLE`, M3 retained `M3_LOADED`). **Note:** Log confirms this APK ran **pre-Step-2** code (`PROBING_EXISTING_TERMINAL` 15.3 s stall + `tag=... execution error` still present); see `docs/M3_PHYSICAL_VALIDATION.md`.

* **2026-12-23 13:30 Physical Run (`a7r3app-arm64-v8a-release.apk`, `17,417,515` B, SHA-256 `8578AAE168CCE647199AA39B7F576378906799AB40B725891A2E093BD1567752`):** Cold single-session chain physically passed — M1 (`0x0BFF -> 0x0336`, `2.864 s` / `1.016 s` active) -> M2 fresh auth (`1.664 s`, **Step 2 `0e57ab3` stall fix verified**, `ProductInfo` `128` -> `/version.txt`, `im.elf` PID `158`) -> M3 (`1.500 s`, `469,540/469,540` B in `29` chunks, `M3_LOADED`) -> post-`M3_LOADED` `StopSenser` (`3.355 s` / `1.570 s` active, `M2 IDLE`, `M3` retained `M3_LOADED`, `M1 NORMAL_USB_MODE_READY`, `usbOpBusy=false`). Remaining minor checks: camera `MENU -> 7th tab` sign-off for this run, fresh M2 probe after battery pull confirming `/tmp_bt` reset to `1024k`, optional `addon_ram_2.so` slot test; next milestone is **M3.5** (`a7r3_fl4.ko` + `default-18.bin` design/safety gate). See `docs/M3_PHYSICAL_VALIDATION.md`.
