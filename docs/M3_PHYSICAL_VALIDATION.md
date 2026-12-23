# M3 Physical Validation Report — Sony ILCE-7RM3

* **Date:** 2026-12-23 (`10:09:35`–`10:13` CET)
* **Status:** **PASSED (Userspace Pure-RAM v1)** — English `Extension Menu` rendered live on camera rear LCD directly from Android USB OTG with zero Python or PC in the loop.
* **Branch / Base Commit:** `feat/m3-pr5-ui-channel` @ `460ef10938478927f66e24648c2b5f0a93c38158` + the 8 runtime/test files committed immediately alongside this report (16 KiB bulk chunking, `df` unavailable fallback, `CameraEventChannel` stream caching, `usbDeviceAttached`/`usbDeviceDetached` refresh, and `M2TRACE` logging).
* **Prior Anchors:**
  * **M1 Anchor:** `80ff40c93e025ff1cfa79036949ae5a15a9509ab` (`7r3tk.apk`, `17,297,549` bytes, SHA-256 `748C6EE327CAB7154B32217E356929D2F6F70F5CD0C483B79417C6EC55B91E1D`)
  * **M2 Anchor:** `main` @ `35409ec` (`app-release.apk`, `17,396,673` bytes, SHA-256 `034EB48109D72AECBABD31CE6584BB4F53A041735833ED9AF7E92E547DD3B21D`)

## Tested APK & Bundled Payload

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