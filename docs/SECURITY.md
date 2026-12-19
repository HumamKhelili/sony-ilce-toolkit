# Security & Safety Posture

## Overview
The SonyILCE Toolkit adheres to rigorous Android security standards and hardware protection guidelines. This document outlines runtime permissions, USB communication security, storage isolation, and safety invariants.

## Security Architecture

### 1. Runtime Permissions & USB Security
- **Explicit Consent**: USB device access requires explicit user authorization via Android's system permission dialog (`ACTION_USB_PERMISSION`).
- **Scoped Intent Handling**: Broadcast receivers for USB events are registered with appropriate security flags (`RECEIVER_EXPORTED` / `RECEIVER_NOT_EXPORTED`).

### 2. Storage Boundaries
- **Local Storage Isolation**: Application data, logs, and cached documents reside securely within app-private scoped storage (`context.filesDir`, `context.cacheDir`).
- **Strict Separation**: Android local storage is strictly separated from camera SD card storage accessed over USB PTP/MTP. The app does not attempt unauthorized direct filesystem mounting of camera media.

### 3. Firmware & Hardware Protection
- **No Unauthorized Modifications**: The injection engine enforces fail-safe stubbing (`NotImplementedInjectionService`), preventing unauthorized control transfers or firmware alterations.
- **Strict Vendor Filtering**: USB device enumeration strictly validates Vendor ID (`0x054C`), isolating communication to authorized Sony hardware.
