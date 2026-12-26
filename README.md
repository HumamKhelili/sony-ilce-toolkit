# SonyILCE Toolkit

[![Flutter](https://img.shields.io/badge/Flutter-3.38.4-02569B?logo=flutter)](https://flutter.dev)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2.20-7F52FF?logo=kotlin)](https://kotlinlang.org)
[![Android](https://img.shields.io/badge/Android-API_21%2B-3DDC84?logo=android)](https://developer.android.com)
[![License](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)

## Overview
The **SonyILCE Toolkit** (`com.racimsystems.sonyilcetoolkit`) is a specialized Android application built with **Flutter**, **Riverpod**, and a high-performance **Kotlin Native Android Plugin**. It interfaces directly with Sony Alpha camera hardware (including the Sony Alpha 7R III / `ILCE-7RM3`) over Android USB Host (OTG), executing bi-directional mode switching, authenticated service mode probing, and in-memory extension payload staging.

---

## Key Features & Milestones

- **Flutter & Riverpod UI**: Material Design 3 frontend built with Flutter, GoRouter, and Riverpod for reactive connection lifecycle management.
- **M1 — USB Mode Switching**: Bi-directional switching between Mass Storage (`0x054C:0x0BFF`) and Service Mode (`0x054C:0x0336`), Senser 3-round challenge-response auth, 516-byte framing, `StartSenser`, and `StopSenser`.
- **M2 — Authenticated Read-Only Probe**: Non-destructive diagnostic inspection verifying camera model/firmware (`/version.txt`), `im.elf` PID status (PID `158`), shared libraries (`libc`, `libdl`), and `/tmp_bt` `tmpfs` storage capacity.
- **M3 — Pure-RAM Payload Stager**: Dynamic ARM32 ELF builder (`Arm32ElfBuilder`), 7 ARMv7 ptrace injection templates (`show_hex`, `mem_writer`, `remote_svc_mmap2`, `remote_svc_cacheflush`, `remote_svc_munmap`, `dlopen_stub`, `remote_dlopen`), 16 KiB `usbfs` chunking, atomic cancellation locks, and poison-reboot safety protections.
- **M3.5 — Verified Hardware Execution**: Live in-memory payload execution (`demo_native_tab7_ram_en.so`, `a7r3_fl4.ko`, `default-18.bin`, `dual_hud_payload.bin`) rendering custom menus directly on the camera LCD screen.
- **Release Signed & ARM64-v8a Ready**: Configured with release signing and built specifically for `arm64-v8a` target devices.

---

## Project Architecture

```
sony-ilce-toolkit/
├── lib/                        # Flutter / Dart Application Layer
│   ├── core/channel/           # MethodChannel & EventChannel bindings
│   └── features/camera/        # Presentation & Domain State (Riverpod, GoRouter)
├── android/                    # Android Native Plugin Layer
│   └── app/src/main/kotlin/
│       └── com/example/myapplication/camera/   # M1/M2/M3 Engine (Kotlin)
│           ├── AndroidM3Transport.kt
│           ├── Arm32ElfBuilder.kt
│           ├── M1Orchestrator.kt
│           ├── M2SessionManager.kt
│           ├── M3Orchestrator.kt
│           ├── M3SessionManager.kt
│           ├── M3Validation.kt
│           ├── SenserAuthManager.kt
│           ├── SenserServiceModeProtocol.kt
│           └── UsbCameraPlugin.kt
├── assets/                     # Extension Payloads & App Icon
│   └── payloads/               # .so, .ko, and .bin RAM payloads
└── docs/                       # Technical Documentation & Physical Validation Logs
```

---

## Documentation

Comprehensive technical documentation is available in the [`docs/`](docs/) directory:
- [Architecture & System Design](docs/ARCHITECTURE.md)
- [Android USB Host Integration](docs/ANDROID_USB.md)
- [Camera Integration & Protocol](docs/CAMERA_INTEGRATION.md)
- [M1 Physical Validation Report](docs/M1_PHYSICAL_VALIDATION.md)
- [M2 Physical Validation Report](docs/M2_PHYSICAL_VALIDATION.md)
- [M3 Design & Safety Specification](docs/M3_DESIGN_AND_SAFETY.md)
- [M3 Physical Validation Report](docs/M3_PHYSICAL_VALIDATION.md)
- [Extension Modules Taxonomy](docs/EXTENSION_MODULES.md)
- [Injection Engine Architecture](docs/INJECTION_ENGINE.md)
- [Security, Safety & Poison Locks](docs/SECURITY.md)
- [Development & Environment Guide](docs/DEVELOPMENT.md)
- [Testing Strategy & Test Matrix](docs/TESTING.md)
- [Dependencies Reference](docs/DEPENDENCIES.md)
- [Reference Project Audit](docs/REFERENCE_PROJECT_AUDIT.md)

---

## Building and Testing

### Prerequisites
- **Flutter SDK**: `3.38.4` or newer (Dart `3.10.3`)
- **Android SDK**: `compileSdk` 35, `minSdk` 21
- **JDK**: JDK 17
- **AGP**: `8.11.1` | **Kotlin**: `2.2.20`

### Flutter Commands
Fetch dependencies:
```bash
flutter pub get
```

Run Flutter unit and widget tests:
```bash
flutter test
```

Export ARM64-v8a Release APK:
```bash
flutter build apk --release --target-platform android-arm64
```

### Android Native Unit Tests
Run the full Kotlin Android JVM test suite (119 passing unit tests covering M1/M2/M3 engine & golden vectors):
```bash
cd android
./gradlew testDebugUnitTest
```

---

## License & Provenance
This project is licensed under the **GNU General Public License v3.0** ([LICENSE](LICENSE)).  
Third-party component notices and credit allocations (including Sony-PMCA-RE and upstream `a7r3-ram-extension-menu`) are detailed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
