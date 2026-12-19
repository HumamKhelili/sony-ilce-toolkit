# Android USB Host API Integration

## Overview
The SonyILCE Toolkit communicates with Sony Alpha camera hardware (such as Sony Alpha 7R III / ILCE-7RM3) via the Android USB Host API (`android.hardware.usb`). This document details device enumeration, permission handling, connection management, and protocol safety rules.

## Core USB Components

### 1. UsbDeviceManager
- Enumerates connected USB devices through `UsbManager.getDeviceList()`.
- Filters devices based on Vendor ID (VID `0x054C` for Sony Corporation) and Product ID specifications defined in `res/xml/device_filter.xml`.
- Extracts device descriptors, interface counts, endpoint addresses, and communication classes.

### 2. UsbPermissionHandler
- Manages runtime permission requests for USB device access using `UsbManager.requestPermission()`.
- Registers broadcast receivers for `ACTION_USB_PERMISSION` intents to handle user consent asynchronously without blocking the main thread.
- Provides fallback handling for denied permissions and device disconnection events.

### 3. UsbConnectionManager
- Establishes communication sessions by opening `UsbDeviceConnection` objects via `UsbManager.openDevice(device)`.
- Claims camera communication interfaces (`UsbInterface`) and configures bulk transfer endpoints (`UsbEndpoint`).
- Manages connection lifecycle (open, claim interface, release, close) ensuring resource cleanup and preventing memory leaks or USB bus lockups.

---

## Safety & Protocol Invariants
- **Vendor Isolation**: USB device discovery matches Sony Vendor ID (`0x054C`) to ignore unassociated peripherals.
- **No Direct Firmware Patches**: Raw USB control transfers are restricted to standard PTP/MTP enumeration and safe property queries; no arbitrary memory injection or undocumented control codes are executed on the device without verification.
- **Lifecycle Resilience**: Automatic teardown and state resetting upon USB cable disconnection or app backgrounding.
