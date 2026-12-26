# SonyILCE Toolkit - System Architecture

## Overview
The **SonyILCE Toolkit** (`com.racimsystems.sonyilcetoolkit`) is architected as a hybrid application combining a reactive **Flutter / Dart** frontend with a low-level **Kotlin Native Android Plugin** communicating directly over the Android USB Host API (`UsbManager`).

---

## Architecture Blueprint

```mermaid
graph TD
    UI[Flutter UI: Presentation & Screens] --> Riverpod[State Management: Flutter Riverpod]
    Riverpod --> Channels[Bridge Layer: MethodChannel & EventChannel]
    Channels --> Plugin[Android Native Plugin: UsbCameraPlugin.kt]
    Plugin --> M1[M1 Orchestrator: USB Mode Switcher]
    Plugin --> M2[M2 Session Manager: Auth & Diagnostic Probe]
    Plugin --> M3[M3 Session Manager & Orchestrator: In-Memory Payload Stager]
    M3 --> ElfBuilder[Arm32ElfBuilder & Ptrace Templates]
    M1 & M2 & M3 --> USB[Android USB Host API: UsbManager & OTG Hardware]
    USB --> Hardware[Sony Alpha Camera: ILCE-7RM3]
```

---

## Architectural Layers

### 1. Flutter Presentation & Core Layer (`lib/`)
- **UI Screens & Widgets**: Declarative Material Design 3 screens (`camera_connection_screen.dart`, `extension_modules_screen.dart`).
- **State Management**: `flutter_riverpod` managing reactive camera state flows (`camera_provider.dart`), connection status, and payload deployment triggers.
- **Routing**: `go_router` managing application navigation paths.
- **Platform Bridge**: `CameraPlatformChannel` (`MethodChannel`) and `CameraEventChannel` (`EventChannel`) broadcasting real-time connection, status, and diagnostic events from native Android code.

### 2. Native Android Plugin Layer (`android/.../camera/`)
- **`UsbCameraPlugin.kt`**: Main Android entry point handling USB device discovery broadcasts, permission callbacks, MethodChannel invocations, and user confirmation safety gates.
- **`M1Orchestrator.kt`**: Manages bi-directional USB mode switching (`0x054C:0x0BFF` Mass Storage $\leftrightarrow$ `0x054C:0x0336` Service Mode) and USB connection lifecycles.
- **`M2SessionManager.kt`**: Conducts 3-round Senser challenge-response authentication, PING keep-alives, `/version.txt` build map inspection, `im.elf` PID status checks (PID `158`), and `/tmp_bt` `tmpfs` capacity inspection.
- **`M3SessionManager.kt` & `M3Orchestrator.kt`**: Executes pure-RAM payload staging via ARM32 ELF builder, 7 ptrace injection templates, 16 KiB `usbfs` chunking, and atomic poison-reboot safety locks.
- **`Arm32ElfBuilder.kt` & `SenserFileTransfer.kt`**: Constructs dynamic ARMv7 relocatable ELF wrappers, NUL-padded 516-byte Senser FileControl (`0xFF01`) frames, and payload buffers.

---

## Architectural Invariants & Safety Principles

1. **USB Detection $\neq$ Firmware Verification**: Discovering a USB device (`VID 0x054C`) does not imply verified camera firmware compatibility. Firmware status defaults to `unknown` until protocol-level authentication succeeds.
2. **Atomic Pre-Ptrace Safety & Sticky Poison Lock**:
   - `M3Orchestrator` locks out cancellation prior to ptrace execution.
   - If an error or abort occurs during injection, `M3SessionManager` retains a sticky `POISONED_REBOOT_REQUIRED` state across USB disconnections to prevent corrupting camera RAM until the user power-cycles the camera.
3. **Explicit User Authorization**: Hardware-mutating operations require explicit user confirmation (`userConfirmedMutations == true`).
4. **Single-Thread Executor & Bounded Timeouts**: All USB I/O runs on a dedicated single-thread executor (`m1Executor`) with strict per-transfer timeouts, preserving clean `StopSenser` recovery.
