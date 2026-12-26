# Testing Strategy & Test Matrix

## Overview
The **SonyILCE Toolkit** enforces a multi-tier testing strategy combining Android JVM unit tests for low-level USB protocols and ARM32 ELF staging, Flutter unit/widget tests for UI state synchronization, and physical hardware validation on camera hardware.

---

## Test Suites & Matrix

### 1. Android JVM Native Unit Tests (119 / 119 Passing)
Location: `android/app/src/test/kotlin/com/example/myapplication/`

| Test File | Test Count | Scope & Covered Functionality |
| :--- | :---: | :--- |
| **`AndroidM3TransportTest.kt`** | 5 | Validates `ProtocolM3Transport`, template loading, and release safety |
| **`AndroidBulkWriteChunkingTest.kt`** | 5 | Verifies 16 KiB `usbfs` bulk write chunking and buffer bounds |
| **`M1OrchestratorTest.kt`** | 25 | Bi-directional Mass Storage $\leftrightarrow$ Service Mode switching & state machine |
| **`M2SessionManagerTest.kt`** | 6 | PING keep-alives, PID 158 checks, `/tmp_bt` capacity inspection |
| **`M3GoldenVectorsTest.kt`** | 5 | Validates 15/15 golden vectors for ARM32 ELF builder & ptrace templates |
| **`M3OrchestratorTest.kt`** | 14 | Atomic pre-ptrace cancellation locks, stage progression, & poison locks |
| **`M3SessionManagerTest.kt`** | 8 | FileControl `0xFF01` framing, sticky poison retention, & payload deployment |
| **`M3ValidationTest.kt`** | 14 | Local `.so` validation, busybox `df` fallback, `/tmp_bt` capacity checks |
| **`SenserAuthTest.kt`** | 22 | 3-round Senser challenge-response auth handshake & packet framing |
| **`SenserServiceModeProtocolTest.kt`** | 15 | Protocol command serializations (`StartSenser`, `StopSenser`, `FileControl`) |

**Execution Command**:
```bash
cd android
./gradlew testDebugUnitTest
```

---

### 2. Flutter Unit & Widget Tests (14 / 14 Passing)
Location: `test/`

| Test File | Scope & Covered Functionality |
| :--- | :--- |
| **`camera_scan_sync_test.dart`** | Verifies initial device scan UI sync and device list events |
| **`extension_payload_test.dart`** | Validates asset payload integrity and SHA-256 digests |
| **`m2_session_test.dart`** | Tests Flutter state integration for M2 read-only probe |
| **`m3_session_test.dart`** | Tests Flutter state integration for M3 RAM payload staging & poison gates |
| **`widget_test.dart`** | Validates base app rendering and theme initialization |

**Execution Command**:
```bash
flutter test
```

---

### 3. Physical Camera Hardware Validation
Physical validation is conducted on actual camera hardware (**Sony Alpha 7R III / ILCE-7RM3**, Firmware 3.10) connected over USB OTG to an Android host device (`realme C85 Pro / RMX5555`).

Comprehensive physical logs are recorded in:
- [`M1_PHYSICAL_VALIDATION.md`](M1_PHYSICAL_VALIDATION.md)
- [`M2_PHYSICAL_VALIDATION.md`](M2_PHYSICAL_VALIDATION.md)
- [`M3_PHYSICAL_VALIDATION.md`](M3_PHYSICAL_VALIDATION.md)
