# M3 & M3.5 Physical Validation Report — Sony ILCE-7RM3

## Upstream v3.6.3 Full Payload — Physical Validation PASSED

**Payload:** `demo_native_tab7_ram.so` (1,113,712 bytes)  
**SHA-256:** `0186e5f591df13bed4ce9fbe82b039d9ed372ad414b77ac7939078fce9114f98`  
**Camera:** Sony ILCE-7RM3, firmware 3.10  
**Recorded in project:** 2026-12-31  
**Status:** Physically validated and adopted as the primary Full flavor (`v363_full`). This supersedes the legacy 469,500-byte M3 v1 payload as the active deployment baseline.

Validation performed over Android USB OTG:
- The 1,113,748-byte logical FileControl payload (1,113,712-byte `.so` plus 36 bytes of file-control header and padded filename) was split into two Senser data chunks of 1,048,576 B and 65,172 B, matching the native framing test.
- The payload was staged in camera RAM under `/tmp_bt`, verified, and dynamically loaded into `im.elf` (PID 158) with `dlopen`.
- The camera rear LCD rendered the seventh `Extension Menu` tab in English.

**Validation boundary:** This evidence applies to the v3.6.3 Full userspace `.so` and its multi-chunk deployment path. It does not by itself validate optional kernel-module insertion, LUT behavior, or other supporting-asset behavior.

## Historical M3 / M3.5 Validation Records (2026-12-23)

The following APK details, logs, and legacy payload references document earlier M3 v1 and M3.5 runs. They are retained as historical evidence and are not the active payload registry.

* **M3.5 Update:** A full deployment (including `a7r3_fl4.ko`, `default-18.bin`, and `dual_hud_payload.bin`) went successful using the latest release APK (`SONYILCE.apk`, size `17,467,952` bytes, SHA-256 `C0C822D5893AB79C44DCF92537A44BA38D08469521A1F1B7C57186037EB6B60D`) today at 15:29 GMT+1.
* **Date:** 2026-12-23 (`10:09:35`–`10:13` CET)
* **Status:** **PASSED (Userspace Pure-RAM v1 & Upstream v3.6.3 Full)** — English `Extension Menu` rendered live on camera rear LCD directly from Android USB OTG with zero Python or PC in the loop.
* **Branch / Base Commit:** `feat/m3-pr5-ui-channel` @ `460ef10938478927f66e24648c2b5f0a93c38158` + the 8 runtime/test files committed immediately alongside this report (16 KiB bulk chunking, `df` unavailable fallback, `CameraEventChannel` stream caching, `usbDeviceAttached`/`usbDeviceDetached` refresh, and `M2TRACE` logging).
* **Prior Anchors:**
  * **M1 Anchor:** `80ff40c93e025ff1cfa79036949ae5a15a9509ab` (`7r3tk.apk`, `17,297,549` bytes, SHA-256 `748C6EE327CAB7154B32217E356929D2F6F70F5CD0C483B79417C6EC55B91E1D`)
  * **M2 Anchor:** `main` @ `35409ec` (`app-release.apk`, `17,396,673` bytes, SHA-256 `034EB48109D72AECBABD31CE6584BB4F53A041735833ED9AF7E92E547DD3B21D`)

## Historical M3 v1 Test APK & Bundled Payload (2026-12-23)

* **Validated APK (ran `10:09` capture):** `build/app/outputs/flutter-apk/app-debug.apk`
  * **Size:** `75,502,314` bytes
  * **Built:** `2026-12-23 09:47:38` (15 minutes after the `09:32:38` edits to `M2SessionManager.kt`, `UsbCameraPlugin.kt`, and `AndroidBulkWriteChunkingTest.kt`)
  * **SHA-256:** `4117DC6A0A3F3F609956D5A64119C6DEF5A24ADC930115B7117B5C36380F349E`
* **Note on Older Release APK:** `build/app/outputs/flutter-apk/app-release.apk` (`17,417,511` bytes, `2026-12-22 14:14:25`, SHA-256 `2DFFA25EC841FDC70CF9748601C89088C137F35E34B16F57BD8FF0A0C4D49817`) predates the `df` fallback, event-stream caching, and 16 KiB bulk-write chunking changes and was **not** the binary exercised in this validation.
* **Bundled Payload:** `assets/payloads/demo_native_tab7_ram_en.so` (`469,500` bytes, SHA-256 `5CFC25D8917D77E74C11F0E68EDD03676D1D1675D4608FE31B5E3EBFF23CC70A`, upstream `14108e6af05f4d2362d2b538cb6fdc114e3b24c3`).
* **Safety Stub:** `NotImplementedInjectionService` (`lib/features/injection/`) remains untouched; M3 v1 is invoked via the confirmation modal on the camera connection screen.

## Hardware Setup

* **Camera:** Sony `ILCE-7RM3` (firmware `3.10`, verified via `/version.txt` fallback; `ProductInfo(1,1)` returned non-fatal `Senser ProductInfo error 128` in `6 ms`)
* **Host Phone:** realme C85 Pro (`RMX5555`, Android 15; `3%` battery during capture)
* **USB Attach State:** Attached already in Service Mode (`/dev/bus/usb/001/003`, VID `0x054C` / `1356`, PID `0x0336` / `822`, `deviceId=1003`, `fileDescriptor=207`)

## Logcat & On-Camera Evidence

### M2 Handoff (`10:09:35.601` – `10:09:56.780`)

* `openTransport`: `5 ms`
* `probeDrain`: `317 ms`
* `probeEchoPing` / `verifyEchoPing`: timed out/failed after `15,393 ms` (`M2ProtocolException: Terminal bulk write failed or short (sent=-1, expected=48)`) before falling back to auth (known non-blocking stall; accounts for ~87% of M2 runtime)
* `startAuth`: `6 ms`, `authenticate`: `71 ms`
* `setTerminalEnable(true)`: `345 ms`, `postEnableDrain`: `27 ms`
* `VERIFYING_PING`: `~22 ms` (`10:09:55.794` – `10:09:55.816`)
* `queryProductInfoModel`: `THROW M2ProtocolException: Senser ProductInfo error 128 (6 ms)` (non-fatal fallback)
* `catVersionTxt`: `29 ms`, `pidofImElf`: `129 ms` (`im.elf` PID `158`), `catImMaps`: `574 ms`
* `READY` (`M2 read-only probe passed (ILCE-7RM3, im.elf PID 158).`) at `10:09:56.780`; `transport.release ok (0 ms)`

### M3 Pure-RAM Deploy (`10:10:03.100` – `10:10:06.178`, `~3.08 s` total)

* State progression with zero timeouts and zero poisoning: `VALIDATING_LOCAL_SO` -> `PREPARING_TMPBT` -> `VERIFYING_TARGET_PROCESS` -> `UPLOADING_HELPERS` -> `UPLOADING_PAYLOAD` -> `ALLOCATING_STUB_PAGE` -> `WRITING_STUB` -> `FLUSHING_ICACHE` -> `CALLING_DLOPEN` -> `VERIFYING_HANDLE` -> `CLEANING_STUB_PAGE` -> `READING_LOG` -> `M3_LOADED`
* **Wire framing & 16 KiB `usbfs` chunking proof:**
  `bulkWriteCommand ok bytes=469540/469540 chunks=29 ep=0x02`
  Exact match: `469,500` B `.so` + `12` B Senser header + `4` B `FileControl` header + `24` B padded `/tmp_bt/addon_ram.so` (`20` chars + `4` NUL bytes) = `469,540` B (`28 * 16,384 + 10,788 = 469,540` B across `29` chunks).
* **Load details (app screenshot):**
  * Slot: `/tmp_bt/addon_ram.so`
  * PID: `158`
  * `dlopen` handle: `0x204090`
  * Warning: `df unavailable on camera (ash: df: not found df: applet not found); verified tmpfs mount (total 16384 KB; free space unverified, matching upstream deploy_ram.py)`
* **`addon.log` output observed:**
  * `SDK_TAB7_ALIVE`
  * `SDK_IOCTL_HOOK=0x6e99ad0`
  * `SDK_IOCTL_ORIG=0x4353070`
  * `SDK_EV_HOOKS=0x1`
  * `SDK_OSAL_HOOK=0x6e998c0`
  * `SDK_OSAL_ORIG=0x40a5ed9`
  * `SDK_PB_HOOKS=0x1`
  * `SDK_PBWAVE_OK`
  * `SDK_LVWAVE_OK`

### Rear-LCD Confirmation (`10:13`)

* 7th tab rendered live in English as `Extension Menu` (`page 2/4`):
  * `Native 4:3 Format` (`Off`)
  * `Bulb 14-bit RAW` (`Off`)
  * `5 Ghz Wi-Fi` (`Off`)
  * `Extended Long Exposure` (`(45"-300")`)
  * `60-fps UI Acceleration` (`Off`)
  * `Rear-LCD 60-fps Live View` (`Off`)
* Note: The four kernel-gated entries appearing disabled/unavailable in M3 v1 is expected behavior because M3 v1 intentionally omits `a7r3_fl4.ko` (deferred to M3.5).

## Power-Cycle & Volatility Finding

* **Power switch OFF/ON:** Does **not** clear the loaded `Extension Menu` (camera switch does not perform the cold reset needed to unload `im.elf` / clear `/tmp_bt`).
* **Battery pull:** Cleanly clears the `Extension Menu`, confirming pure-RAM volatility and no flash modification.

## Observed Findings (Non-Blocking) & Open Coverage Gaps

* **15.4 s M2 probe-first stall:** `verifyEchoPing` waited `15,393 ms` (`sent=-1, expected=48`) on a closed terminal before running `startAuth`/`authenticate` (`77 ms` combined). Follow-up fix planned to force fresh auth (and remove nested double `m2TraceStep` around `probeEchoPing`/`verifyEchoPing`).
* **`df` absent on `ILCE-7RM3` fw `3.10` BusyBox:** Camera returned `ash: df: not found` / `df: applet not found`. Fallback validates `/proc/mounts` `tmpfs` and `size=` (`16384 KB` total; free space unverified).
* **Misleading `M2TRACE` task tags:** `UsbCameraPlugin.submitUsbTask` logs `tag=M1 switch execution error`, `tag=M2 read-only probe execution error`, and `tag=M3 pure-RAM deploy execution error` on every run including successes.
* **Unrelated logcat noise:** `VM exiting` (PID `11701`) and `com.alibaba.one.android.inner.DeviceInfoCapturerFull` `DeadObjectException` (PID `10949`) originate from background Android processes, not `sony-ilce-toolkit` (PID `11131`).
* **Not exercised in this capture:**
  * Post-`M3_LOADED` `StopSenser` (`Return to Normal USB Mode`, `0x0336 -> 0x0BFF`) recovery check.
  * Cold `0x0BFF -> 0x0336 -> M2 -> M3` single-session chain (this capture attached directly in `0x0336`).
  * Second-slot load (`addon_ram_2.so`).
  * Fresh read-only M2 probe after battery pull confirming `/tmp_bt` reset back to `1024k`.

## Automated Verification (Pre-Commit Tree, Separate Tier)

* **Android JVM Unit Tests (JDK 17):** `119/119` passed (`0` failures, `0` errors, `0` skipped)
  * Suites: `AndroidM3TransportTest` (`5/5`), `AndroidBulkWriteChunkingTest` (`5/5`), `M2SessionManagerTest` (`6/6`), `SenserServiceModeProtocolTest` (`15/15`), `M1OrchestratorTest` (`25/25`), `M3GoldenVectorsTest` (`5/5`), `M3OrchestratorTest` (`14/14`), `M3SessionManagerTest` (`8/8`), `M3ValidationTest` (`14/14`), `SenserAuthTest` (`22/22`)
* **Flutter Tests:** 00:14 +14: All tests passed!
* **Flutter Analyze:** `0` errors, `0` warnings, `5` info (5 issues found. (ran in 10.8s))


## Physical Validation Run — 2026-12-23 (Full M2 -> M3 -> Post-`M3_LOADED` `StopSenser`)

> **Important:** ADB traces prove this APK was built **without** the Step 2 `force fresh auth` / `opLabel` patch (`PROBING_EXISTING_TERMINAL` + 15.3 s stall and `tag=... execution error` logs are still present). Do **not** cite this run as validation of Step 2.

### Artifact Under Test
* **File:** `build/app/outputs/flutter-apk/7r3app-arm64-v8a-release.apk`
* **Exact Size:** 17,417,515 bytes (~16.61 MiB)
* **SHA-256:** `1565DEE31CD3EE8B2445556FE80C9F4A7DEE272E5582440B993B772F2C90E82F`
* **Export Timestamp:** 2026-12-23 12:43:03 (local, CET)
* **App PID (this run):** `29665` (worker thread `pool-3-thread-1`)

### Observed Physical Timeline (ADB `M2TRACE` / `UsbHostManager`)
| Phase | Start -> End | Duration | Key Evidence / Notes |
| --- | --- | ---: | --- |
| **Service Mode Attach & Open (`0x054C:0x0336`)** | `12:50:16.748` -> `12:50:18.434` | `1.686 s` | Log begins at `/dev/bus/usb/001/005` (`vid=1356`, `pid=822` = `0x054C:0x0336`); permission granted (`1.612 s` user prompt), `fd=181`, `SERVICE_MODE_READY`, `usbOpBusy=false`. |
| **M2 Read-Only Probe (pre-Step-2 code)** | `12:50:26.327` -> `12:50:43.523` | `17.196 s` | `openTransport` 4 ms; `probeDrain` 299 ms + `probeEchoPing`/`verifyEchoPing` **stalled 15,302 ms** (`sent=-1, expected=48`); `startAuth` 12 ms + `authenticate` 21 ms; `setTerminalEnable(true)` 335 ms + ~500 ms settle + `postEnableDrain` 3 ms; `VERIFYING_PING` 18 ms; `queryProductInfoModel` threw `Senser ProductInfo error 128` (3 ms) -> fell back via `/version.txt` (31 ms); `pidofImElf` 104 ms; `catImMaps` 426 ms; `READY` (`ILCE-7RM3`, `im.elf` PID `158`); `transport.release` 0 ms. (~`1.594 s` active time excluding the 15.602 s probe-first overhead.) |
| **M3 Pure-RAM Deploy (`M3_LOADED`)** | `12:50:57.359` -> `12:50:59.416` | `2.057 s` | Clean progression through `VALIDATING_LOCAL_SO` -> `PREPARING_TMPBT` (117 ms) -> `VERIFYING_TARGET_PROCESS` (784 ms) -> `UPLOADING_HELPERS` (155 ms) -> `UPLOADING_PAYLOAD` (`bulkWriteCommand ok bytes=469540/469540 chunks=29 ep=0x02`) -> `ALLOCATING_STUB_PAGE` (167 ms) -> `WRITING_STUB` (70 ms) -> `FLUSHING_ICACHE` (190 ms) -> `CALLING_DLOPEN` (160 ms) -> `VERIFYING_HANDLE` (14 ms) -> `CLEANING_STUB_PAGE` (175 ms) -> `READING_LOG` (25 ms) -> `M3_LOADED`, `usbOpBusy=false`. Zero retries or errors. |
| **`StopSenser` After `M3_LOADED`** | `12:51:07.597` -> `12:51:09.058` | `1.461 s` | `StopSenser` control transfer returned `-1` (expected STALL/disconnect); kernel detached `/dev/bus/usb/001/005` (`0x054C:0x0336`) in **9 ms** (`12:51:07.610`); M2 reset to `IDLE`; `UsbConnectionManager` closed `deviceId=1005`; **M3 retained `M3_LOADED`**; kernel re-enumerated `/dev/bus/usb/001/006` as Mass Storage `054c:0bff` (`Sony/ILCE-7RM3/2.00`, serial `<REDACTED>`, class 8/6/80, endpoints `0x81`/`0x02` max 512 B) at `12:51:08.991` (**1.390 s** after `StopSenser`). |

### Unrelated Host Log Noise
* `12:50:19.769` `W/System.err`: `NoSuchFieldException: mSnapshotBundle` in `android.window.TaskSnapshot` originates from PID `4670` (`com.oplus.basecommon` / ColorOS launcher `OplusTaskThumbnailCacheImpl`), not app PID `29665`.

### Verified vs. Still Unverified After This Log
* **Physically verified here:**
  * Post-`M3_LOADED` `StopSenser` recovery cleanly tears down `0x054C:0x0336` and re-enumerates `0x054C:0x0BFF` Mass Storage while keeping M2 `IDLE` and M3 state at `M3_LOADED`.
  * End-to-end M2 (`ProductInfo` error `128` -> `/version.txt` fallback) -> M3 (`469,540` B wire transfer, `M3_LOADED` in `2.06 s`) -> `StopSenser` sequence completes in one session with `usbOpBusy=false` after each task.
* **Not proven by this log / still pending:**
  * **Step 2 (`force fresh auth`, `opLabel`, post-enable `verifyEchoPing` trace):** absent from this APK; requires verifying working tree state, rebuilding, and re-running.
  * **Cold `0x0BFF -> 0x0336` M1 switch:** log excerpt begins at `0x054C:0x0336` attach (`/dev/bus/usb/001/005`).
  * **App-side `NORMAL_USB_MODE_READY` & `submitUsbTask END` for `StopSenser`:** log excerpt ends at `USB Device Attached: /dev/bus/usb/001/006`.
  * **Runtime details not printed in `M2TRACE`:** `dlopen` handle, chosen slot path, `addon.log` tail, M3 retention warning text, and post-unplug camera menu check.


## Physical Validation Run — 2026-12-23 13:30 (Cold Single-Session Chain, Step 2 Verified in Logs)

* **Status:** **PASSED (Userspace Pure-RAM M3 v1)** — full cold `0x0BFF -> M1 -> M2 -> M3 -> StopSenser -> 0x0BFF` chain completed in one session with zero retries or errors.
* **Branch / HEAD at Build:** `0e57ab3` (`0e57ab3a1563bea898b5347988839d2a5eacf02a`) *(log signatures confirm Step 2 `0e57ab3` behavior: no `PROBING_EXISTING_TERMINAL` stall, direct `VERIFYING_PING` post-enable, clean `op=` task labels)*
* **Verification Scope:** Physical camera run recorded via Android `adb` logcat (`M2TRACE` / `UsbHostManager`). `NotImplementedInjectionService` remains unchanged; M3 v1 excludes kernel modules (`a7r3_fl4.ko`, `default-18.bin`) and dual-HUD payload.

### Artifact Under Test
* **File Name:** `a7r3app-arm64-v8a-release.apk`
* **File Path:** `build/app/outputs/flutter-apk/a7r3app-arm64-v8a-release.apk`
* **Exact Size:** `17,417,515` bytes (`~16.61 MiB`)
* **SHA-256:** `8578AAE168CCE647199AA39B7F576378906799AB40B725891A2E093BD1567752`
* **Export Time:** `2026-12-23 13:26:32` (local, CET)
* **Process / Worker Thread:** app PID `23561`, executor thread `pool-3-thread-1` (tid `24630`)

### Observed Physical Timeline (ADB `M2TRACE` / `UsbHostManager`)

| Phase | Start → End | Duration | Key Evidence / Notes |
| --- | --- | ---: | --- |
| **Cold MSC Attach & Open (`0x054C:0x0BFF`)** | `13:30:20.684` → `13:30:28.194` | `7.510 s` | `/dev/bus/usb/001/002` (`vid=1356 pid=3071`, `deviceId=1002`); EventChannel attached at `13:30:25.773` (`getM2Status`, `getM3Status`, `listUsbDevices`); opened `fd=158` in `2 ms`. |
| **M1 Switch (`0x0BFF` → `0x0336`)** | `13:30:32.181` → `13:30:35.045` | `2.864 s` (`1.016 s` active) | `StartSenser` returned `-1` (expected STALL/transition); kernel removed `001/002` at `13:30:32.477`, M2/M3 emitted `IDLE`, app closed `deviceId=1002`; kernel added `001/003` (`054c:0336`, `Sony USB Device`, config 1 / if 0 / alt 0, class `255/0/0`, bulk `0x81`/`0x02`/`0x83`/`0x04` max `512 B`) at `13:30:33.027` (`550 ms` gap); USB permission prompt (`requestCode=1000`) granted in `1.848 s`; opened `fd=181`, `SERVICE_MODE_READY`, `usbOpBusy=false`. |
| **M2 Read-Only Probe (Fresh Auth)** | `13:30:41.139` → `13:30:42.803` | `1.664 s` | `openTransport` `2 ms`; `startAuth` `1 ms` + `authenticate` `16 ms`; `setTerminalEnable(true)` `359 ms` + `501 ms` settle + `postEnableDrain` `3 ms`; `verifyEchoPing` `54 ms`; `queryProductInfoModel` threw `Senser ProductInfo error 128` (`3 ms`, expected fallback); `catVersionTxt` `20 ms`; `pidofImElf` `109 ms`; `catImMaps` `479 ms`; `READY (ILCE-7RM3, im.elf PID 158)`; `transport.release` `0 ms`, `usbOpBusy=false`. **No `PROBING_EXISTING_TERMINAL` stall** (`15.532 s` faster than prior `17.196 s` run). |
| **M3 Pure-RAM Deploy (`M3_LOADED`)** | `13:30:49.620` → `13:30:51.120` | `1.500 s` | `VALIDATING_LOCAL_SO` (`9 ms`) → `PREPARING_TMPBT` (`96 ms`) → `VERIFYING_TARGET_PROCESS` (`584 ms`) → `UPLOADING_HELPERS` (`104 ms`) → `UPLOADING_PAYLOAD` (`199 ms`, `bulkWriteCommand ok bytes=469540/469540 chunks=29 ep=0x02`) → `ALLOCATING_STUB_PAGE` (`82 ms`) → `WRITING_STUB` (`67 ms`) → `FLUSHING_ICACHE` (`63 ms`) → `CALLING_DLOPEN` (`120 ms`) → `VERIFYING_HANDLE` (`13 ms`) → `CLEANING_STUB_PAGE` (`118 ms`) → `READING_LOG` (`37 ms`) → `M3_LOADED`, `usbOpBusy=false`. *(Queue/setup before `VALIDATING_LOCAL_SO`: `8 ms`.)* |
| **`StopSenser` After `M3_LOADED`** | `13:30:56.520` → `13:30:59.875` | `3.355 s` (`1.570 s` active) | `StopSenser` returned `-1` (expected STALL/disconnect); kernel removed `001/003` (`0x0336`) in `7 ms` (`13:30:56.530`); M2 reset to `IDLE`, **M3 retained `M3_LOADED`**, app closed `deviceId=1003`; kernel re-enumerated `001/004` (`054c:0bff`, `Sony/ILCE-7RM3/2.00/<REDACTED>`, MSC class `8/6/80`, `0x81`/`0x02` max `512 B`) at `13:30:57.761` (`1.231 s` after detach); USB permission prompt (`requestCode=1001`) granted in `1.785 s`; opened `fd=181`; emitted M2 `IDLE`, M3 `M3_LOADED`, M1 `NORMAL_USB_MODE_READY`, `usbOpBusy=false`. |

### Payload Wire Check
* `bulkWriteCommand ok bytes=469540/469540 chunks=29 ep=0x02`: matches `demo_native_tab7_ram_en.so` (`469,500` B, SHA-256 `5CFC25D8917D77E74C11F0E68EDD03676D1D1675D4608FE31B5E3EBFF23CC70A`) + `40` B framing (`12` B Senser header + `4` B `FileControlHeader` + `20` B `/tmp_bt/addon_ram.so` + `4` B NUL padding), sent in `29` chunks (`≤16,384` B/chunk).

### Benign / Unrelated Log Noise
* `13:30:20.686` / `13:30:22.026`: `sinkNull=true` before Flutter subscribed to `EventChannel` at `13:30:25.773` (harmless; Flutter queried initial state immediately on attach).
* `13:30:36.317` / `13:31:01.172`: duplicate `usbDeviceAttached` + `listUsbDevices` ~`1.3 s` after USB permission grant (benign post-dialog resume).
* `13:30:22.163`, `13:30:36.428`, `13:31:01.299`: `W System.err: NoSuchFieldException: mSnapshotBundle` in PID `4670` (`com.oplus.basecommon` / ColorOS launcher), unrelated to app PID `23561`.
* `13:31:36.523`: `AndroidRuntime: VM exiting with result code 0` in unrelated PID `19482`.

### Verified vs. Still Unverified After This Log
* **Physically verified in this capture:**
  * Full cold single-session chain (`0x0BFF -> M1 -> M2 -> M3 -> StopSenser -> 0x0BFF`) completing in `5.750 s` active time (`9.383 s` incl. USB prompts).
  * Step 2 (`0e57ab3`) fixes in the field: fresh-auth M2 (`1.664 s`, no probe-first stall), clean `op=` trace labels, direct post-enable `verifyEchoPing`.
  * Complete app-side `StopSenser` teardown: `M2 IDLE`, `M3` retains `M3_LOADED`, `M1 NORMAL_USB_MODE_READY`, `usbOpBusy=false`.
* **Not covered by this logcat excerpt:**
  * Exact `git rev-parse HEAD` SHA at build time (verify locally before locking `0e57ab3 (0e57ab3a1563bea898b5347988839d2a5eacf02a`).
  * Camera-side `MENU -> 7th tab` confirmation specific to this `13:30` run *(previously verified on earlier M3 build)*.
  * Fresh M2 probe after battery pull confirming `/tmp_bt` resets back to `1024k`.
  * Optional second-slot load (`addon_ram_2.so`).

## Full KMOD + default LUT deployment path — app enabled, physical acceptance pending

**Guided app behavior:** Full deployment requests `includeKernelModule=true`. Native preflight resolves the v3.6.3 release-set assets, validates their expected metadata, stages the default LUT bundle, and inserts the kernel module if it is not already loaded.

Pinned assets:
- `a7r3_fl4.ko`: 51,088 bytes; SHA-256 `9338ea669d66ce34132180009c6f2b6cc752115624c1bb97aebc70bc01565513`; expected `vermagic=3.0.27_nl-rt106+ SMP preempt mod_unload ARMv7`.
- `default-18.bin`: 38,832 bytes; SHA-256 `10324993f97fbacf9772739eb8afb8ac84bbd7f244bb5510ac8b588d3d13484f`.

A JVM regression exercises this path using the exact repository assets and verifies that the fake transport receives the module and LUT and returns the expected `MOD_OK` insertion response. This is automated evidence only.

**Physical acceptance remains pending:** on ILCE-7RM3 FW 3.10, confirm real module insertion (`INSMOD_RC_0` and `MOD_OK`), module presence in `/proc/modules`, expected LUT-ready status in `/tmp_bt/addon.log`, KMOD-backed camera controls, successful M3 completion, and verified normal Mass Storage restoration.

**Failure/recovery boundary:** the app does not call `rmmod` or `dlclose`. If module insertion succeeds but a later userspace deployment stage fails, the module may remain active until a full cold power-cycle (power off, remove and reinsert the battery). Do not treat a normal power OFF/ON as a clean reset.

**Known exclusions:**
- Dual HUD v2 is camera-specific. Upstream reads `/usr/share/app/viewStlrec.uxc`, verifies the known FW3.10 record fingerprints, builds the 5,021-byte DHU2 runtime payload, and stages `/tmp_bt/dual_hud_v2_payload.bin`. This Android app does not yet implement that read/generate/stage sequence; it does not substitute the legacy 2,392-byte v1 payload.
- The separate `a7r3-log-rec709.zplook` is bundled but not staged by M3. The guided path stages only the default 18-look `default-18.bin` pack.
- PTP RAW remains off by default. Some features may need explicit in-camera configuration.
