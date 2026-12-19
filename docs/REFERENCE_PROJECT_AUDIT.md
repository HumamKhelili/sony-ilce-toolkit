# SonyILCE Toolkit - Reference Project Audit Document

## Overview
This document serves as the authoritative technical reference and architectural audit record for the SonyILCE Toolkit Android application. It documents core architectural boundaries, safety invariants, protocol constraints, and storage delineations regarding Sony Alpha 7R III (ILCE-7RM3) support and experimental RAM extensions.

---

## Architectural Constraints & Refinements

### 1. USB Device vs Camera Firmware Detection
- **Rule**: USB device detection (via Android USB Host API, VID/PID matching, and descriptor parsing) must **never** be confused with or treated as camera firmware verification.
- **Implementation**: When a USB device is enumerated or connected, its hardware properties (VID `0x054C`, Product ID, endpoints, descriptors) are parsed into a `CameraDevice` object. However, the camera firmware state (`CameraFirmware`) explicitly initializes with `CompatibilityStatus.unknown` (or `unverified`) and version `"Unknown"`. Firmware version and compatibility status can only transition from `unknown` upon successful execution and cryptographic/protocol handshake via the camera communication protocol.

### 2. Extension Modules Catalog Taxonomy
- **Rule**: The extension modules catalog must strictly distinguish between four states of availability and verification:
  1. `documentedFeature`: A feature described in documentation or design notes.
  2. `localDocumentAvailable`: Documentation or resource bundle available in local app storage.
  3. `detectedInCamera`: A module or service signature detected via camera enumeration/interface queries.
  4. `verifiedActive`: A module verified as actively running or injected on the camera.
- **Safety**: Never represent a `documentedFeature` as installed or operational without concrete runtime evidence.

### 3. USB Connection vs Injection Engine Independence
- **Rule**: USB connection management (`UsbConnectionManager`, platform channel bridge) is completely decoupled from the injection engine (`InjectionService`), supporting experimental RAM extensions safely.
- **Verification**: The USB bridge must be fully functional, testable, and robust for device enumeration, permissions, opening, and closing without requiring or implementing Service Mode switching or binary injection logic.

### 4. No Invented Protocols or Hardware Magic
- **Rule**: Do not invent USB control transfer payloads, proprietary Sony camera firmware patching commands, or speculative memory addresses.
- **Audit**: All hardware interactions are guarded by abstraction layers (`InjectionService`). Unsupported or unverified operations delegate to `NotImplementedInjectionService`, which throws explicit unsupported operation exceptions or returns safe mock/stub states.

### 5. Local Storage vs Camera SD Card Separation
- **Rule**: Android-accessible local storage (Scoped Storage / App Documents / SAF) is strictly separated from the camera's internal SD card accessed over USB OTG.
- **Boundary**: The application does not assume Storage Access Framework (SAF) can directly traverse or mount the camera's internal SD filesystem over MTP/PTP without explicit protocol channel bridging.

### 6. Safety-First Guarantees
- **Rule**: No automatic injection, persistent firmware modifications, kernel-module unloading, or arbitrary USB control transfers are executed.
- **State**: Mock camera and injection states (`MockInjectionService`) are provided for testing and UI development without risking camera hardware integrity.

---

## Unresolved Technical Questions & Research Items
1. **PTP/MTP Protocol Tunneling**: Detailed packet specifications for Sony remote control command encapsulation over USB bulk endpoints require further vendor protocol reverse engineering or official SDK integration.
2. **Service Mode Triggering**: Safe entry sequences into service/diag mode on Sony Alpha cameras (ILCE-7RM3) remain undocumented and are stubbed out via `NotImplementedInjectionService` to prevent bricking or warranty voiding.
