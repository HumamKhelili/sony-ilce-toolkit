# SonyILCE Toolkit - Development Journal

This development journal records the technical milestones, architectural decisions, platform scaffolding, native bridge integration, physical device testing, and validation results for the **SonyILCE Toolkit** application.

---

## 1. Project Rebranding: From "A7R3 Toolkit" to "SonyILCE Toolkit"
- **Objective**: Generalize and professionalize the application branding from a model-specific name ("A7R3 Toolkit") to the broader Sony Interchangeable Lens Camera Electronic (ILCE) ecosystem designation ("SonyILCE Toolkit"), ensuring future extensibility for other Sony Alpha bodies while preserving core ILCE-7RM3 optimizations.
- **Actions Taken**:
  - Updated application package identity, display names, and build identifiers.
  - Rebranded string resources (`strings.xml`), documentation (`README.md`, `CHANGELOG.md`), and UI headers.
  - Aligned repository structure and test suites with the `SonyILCE` nomenclature.

---

## 2. Android Platform Scaffold & Configuration
- **Objective**: Establish a robust Android platform foundation supporting USB Host mode, modern Android security requirements, and build reproducibility.
- **Key Scaffold Components**:
  - **`AndroidManifest.xml`**:
    - Added `<uses-feature android:name="android.hardware.usb.host" android:required="false" />` to allow installation on non-host devices while fully enabling USB capabilities when connected.
    - Configured intent filters for `android.hardware.usb.action.USB_DEVICE_ATTACHED` and meta-data referencing `xml/device_filter.xml` for automatic accessory recognition.
    - Ensured target SDK compatibility and secure component exports.
  - **`strings.xml`**:
    - Defined official app label `@string/app_name` as `"SonyILCE Toolkit"`.
  - **`local.properties`**:
    - Configured correct SDK and Flutter paths (`sdk.dir`, `flutter.sdk`) ensuring smooth Gradle compilation and plugin registration.

---

## 3. Kotlin Native USB Host API Bridge Integration
- **Objective**: Implement a robust, high-performance Kotlin-to-Flutter native bridge for USB device communication with Sony ILCE cameras.
- **Component Architecture**:
  - **`UsbCameraPlugin`**: Acts as the central Method and Event channel dispatcher bridging Dart UI/domain layers to native Android `UsbManager` APIs.
  - **`UsbDeviceManager`**: Handles device enumeration, identification of Sony Vendor ID (`0x054C`), metadata parsing (VID/PID hex formatting, interface endpoints, serial numbers), and permission state checks.
  - **`UsbPermissionHandler`**: Manages asynchronous USB permission requests (`PendingIntent`, `BroadcastReceiver`) with Android 14+ (`RECEIVER_EXPORTED`) and Android 12+ (`FLAG_MUTABLE`) compatibility, preventing permission deadlock and race conditions.
  - **`UsbConnectionManager`**: Manages session opening/closing, file descriptor acquisition (`fileDescriptor`), raw descriptor extraction via Base64 encoding, and live connection status telemetry.

---

## 4. Physical Device Deployment & Debugging on `RMX5555`
- **Objective**: Deploy, test, and debug the application and USB bridge on physical Android hardware (`RMX5555`).
- **Debugging & Execution Highlights**:
  - Connected device `RMX5555` via ADB with USB debugging enabled.
  - Verified USB Host mode capability and OTG cable attachment.
  - Validated permission dialog prompt flow and successful grant handling upon attaching USB test accessories / Sony camera hardware.
  - Inspected Logcat output (`UsbCameraPlugin`, `UsbPermissionHandler`, `UsbConnectionManager`) confirming zero uncaught exceptions, correct lifecycle management, and stable channel communication.

---

## 5. Test Suite Execution & Verification
- **Objective**: Verify code correctness through comprehensive automated testing across Flutter and Android test suites.
- **Verification Results**:
  - **Flutter Tests (`flutter test`)**:
    - Executed widget smoke tests and dashboard navigation state tests.
    - **Result**: `00:19 +1: All tests passed!` successfully.
  - **Gradle Unit Tests (`app:testDebugUnitTest`)**:
    - Executed JVM unit test suite verifying repository models, injection services, and business logic.
    - **Result**: `BUILD SUCCESSFUL` with all test cases passing cleanly.

---

## 6. PHASE 1 — Sony A7R III Mass Storage → Service Mode Switching (M1)
- **Objective**: Implement upstream M1 (Mass Storage mode `0x0BFF` to Service Mode `0x0336`) switching inside the Android USB Host bridge using pure Android `UsbDeviceConnection` APIs, adhering strictly to upstream `m1_switch.py` and `crypto.py`.
- **Key Implementation Components**:
  - **`SenserAuthManager`**:
    - Implemented Sony's faulty SHA-1 padding bug (`sha1Faulty`) bit-for-bit in Kotlin (`length = len(message) & 0x1F`).
    - Implemented packet framing (516-byte fixed packets with big-endian 16-bit negated command header and salt).
    - Implemented StartSenser control request (`0x43`, `1`, `0x37FF`, `0xD7AA`) and the 3-round Senser authentication handshake (`packet(1)` -> digest -> `packet(3)`), followed by the final `packet(5)` asserting return code `6`.
  - **`SenserAuthTest`**:
    - Added unit test suite validating `sha1Faulty` calculation, packet return-code decoding logic, and PID constants.
- **Verification Results**:
  - **Unit Tests (`flutter test`)**: All unit tests including `SenserAuthTest` passed successfully (`+4: All tests passed!`).

