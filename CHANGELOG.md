# Changelog

All notable changes to the SonyILCE Toolkit project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to Semantic Versioning.

## [1.1.0] - 2026-12-17
### Added
- **First Successful Physical M1 Round-Trip Validation**: Successfully validated bi-directional M1 switching on live hardware using a Sony ILCE-7RM3 (firmware 3.10) connected via USB OTG to an Android 15 device (`realme C85 Pro`) running the Release APK (`7r3tk.apk`, SHA-256: `748C6EE327CAB7154B32217E356929D2F6F70F5CD0C483B79417C6EC55B91E1D`), confirming both Mass Storage (`0x054C:0x0BFF`) → Service Mode (`0x054C:0x0336`) and StopSenser return transition (`NORMAL_USB_MODE_READY`). Documented in `docs/M1_PHYSICAL_VALIDATION.md`.

### Changed
- **Project Consolidation**: Consolidated the repository into the canonical multi-screen Flutter application (`lib/` + `android/app/`), removing the obsolete root-level `app/` prototype and its root Gradle files after archiving a backup.
- **M1 Migration & SHA-1 Fix**: Migrated `SenserAuthManager.kt` and `SenserAuthTest.kt` into `android/app/src/main/kotlin/com/example/myapplication/camera/` and `android/app/src/test/kotlin/com/example/myapplication/`, fixed the `sha1()` message-truncation and negative-modulo padding bugs against upstream `crypto.py` (covered by 32/33/55/56/64/65-byte regression tests), and integrated `executeM1Switch(UsbConnectionManager)` with the canonical USB connection manager.

## [1.0.0] - 2026-05-01
### Added
- **Project Rebranding**: Successfully transitioned project and UI branding from "A7R3 Toolkit" to "SonyILCE Toolkit" for broader Sony Alpha ecosystem support while maintaining ILCE-7RM3 specialization.
- **Android Platform Scaffold**: Resolved platform configuration including `AndroidManifest.xml` (USB host features, device filters, intent filters), `strings.xml` app label, and `local.properties` SDK/Flutter environment setup.
- **Kotlin Native USB Host API Bridge**: Integrated high-performance native USB bridge (`UsbCameraPlugin`, `UsbDeviceManager`, `UsbPermissionHandler`, `UsbConnectionManager`) supporting device enumeration, VID/PID matching (`0x054C`), asynchronous permission grants with Android 14+ flags, and session/file descriptor management.
- **Physical Device Deployment & Debugging**: Completed deployment and live debugging on connected Android device (`RMX5555`), verifying stable OTG connection and permission prompt handling.
- **Test Suite Verification**: Executed and verified comprehensive test suites including `flutter test` widget/unit tests and Gradle JVM unit tests (`app:testDebugUnitTest`), achieving 100% pass rate.
- Jetpack Compose UI with Material Design 3 and Edge-to-Edge layout support.
- Jetpack Navigation 3 (`androidx.navigation3`) state-driven navigation architecture.
- Camera repository domain models (`CameraDevice`, `CameraFirmware`, `CameraConnectionState`).
- Four-tier extension modules taxonomy catalog and experimental RAM extension support hooks.
- Safe injection engine with `MockInjectionService` and `NotImplementedInjectionService` safety guardrails.
