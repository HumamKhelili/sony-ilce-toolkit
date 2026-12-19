# Camera Integration & Firmware Verification

## Overview
This document specifies how the SonyILCE Toolkit integrates with camera hardware (specifically Sony Alpha 7R III / ILCE-7RM3), manages connection states, and handles firmware version verification and experimental extension hooks.

## Camera Domain Models

### 1. CameraDevice
- Represents the physical camera connected via USB.
- Contains metadata: device name, vendor ID (`0x054C`), product ID, serial number, and connection timestamp.

### 2. CameraConnectionState
- Represents the lifecycle of the camera session:
  - `Disconnected`: No camera attached or detected.
  - `Connected`: USB device detected and opened successfully.
  - `PermissionRequested`: Awaiting user authorization for USB access.
  - `Authenticated`: Protocol handshake successful; camera ready for operations.
  - `Error`: Connection failure or unsupported protocol state.

### 3. CameraFirmware
- Captures firmware version information and compatibility status.
- **Critical Rule**: USB device detection **never** equates to firmware verification. When a camera is first connected, `CameraFirmware` initializes with `CompatibilityStatus.unknown` and version `"Unknown"`. Firmware compatibility is verified only after explicit protocol verification and handshake procedures.

---

## Repository Pattern (`CameraRepository`)
- Abstracts data sources from presentation ViewModels.
- `CameraRepositoryImpl` coordinates between `UsbDeviceManager`, `UsbConnectionManager`, and camera command channels.
- Emits reactive state flows (`StateFlow<CameraConnectionState>`) to update UI components in real-time.
